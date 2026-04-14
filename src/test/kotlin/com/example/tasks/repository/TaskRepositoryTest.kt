package com.example.tasks.repository

import com.example.tasks.model.Task
import com.example.tasks.model.TaskStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.JdbcClientAutoConfiguration
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.TestPropertySource
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Интеграционный тест репозитория.
 *
 * Используем @JdbcTest: поднимает H2 in-memory и JdbcClient/JdbcTemplate,
 * но транзакционно откатывает всё после каждого теста — данные не
 * утекают между кейсами. Flyway по умолчанию в @JdbcTest выключен,
 * поэтому явно включаем FlywayAutoConfiguration: нам нужна миграция V1,
 * создающая таблицу tasks.
 *
 * ТЗ допускает покрытие репозитория интеграционными тестами как
 * альтернативу моку JdbcClient — это честнее: проверяется и SQL,
 * и маппинг, и реальное поведение БД (UPDATE ... CURRENT_TIMESTAMP,
 * LIMIT/OFFSET, индексы, типы колонок).
 */
@JdbcTest
@Import(value = [TaskRepository::class])
@org.springframework.boot.autoconfigure.ImportAutoConfiguration(
    classes = [
        FlywayAutoConfiguration::class,
        JdbcTemplateAutoConfiguration::class,
        JdbcClientAutoConfiguration::class,
    ],
)
@TestPropertySource(properties = [
    // Принудительный режим PostgreSQL-совместимости — тот же, что и в prod-профиле.
    "spring.datasource.url=jdbc:h2:mem:tasks-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.flyway.enabled=true",
    "spring.flyway.locations=classpath:db/migration",
])
class TaskRepositoryTest @Autowired constructor(
    private val repository: TaskRepository,
    // JdbcClient нужен для кейсов, которые обходят репозиторий: проверить
    // CHECK-констрейнт, например, нельзя через save(Task) — enum исключает
    // невалидное значение ещё до SQL.
    private val jdbcClient: JdbcClient,
) {

    private fun newTask(
        title: String = "t",
        description: String? = "d",
        status: TaskStatus = TaskStatus.NEW,
        createdAt: LocalDateTime = LocalDateTime.now(),
    ): Task = Task(
        id = null,
        title = title,
        description = description,
        status = status,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    @Test
    @DisplayName("save присваивает id и findById возвращает ту же задачу")
    fun saveAndFindById() {
        val saved = repository.save(newTask(title = "First"))

        assertNotNull(saved.id)
        val fetched = repository.findById(saved.id!!)
        assertNotNull(fetched)
        assertEquals("First", fetched!!.title)
        assertEquals(TaskStatus.NEW, fetched.status)
    }

    @Test
    @DisplayName("findById возвращает null для несуществующей задачи")
    fun findByIdReturnsNull() {
        assertNull(repository.findById(9999L))
    }

    @Test
    @DisplayName("updateStatus меняет статус и поднимает updated_at")
    fun updateStatusBumpsUpdatedAt() {
        // createdAt намеренно в прошлом, чтобы CURRENT_TIMESTAMP точно оказался позже.
        // truncatedTo(MICROS): H2 TIMESTAMP хранит с точностью до микросекунд,
        // наносекунды Kotlin/JVM пропадут при round-trip — обрезаем заранее,
        // чтобы equals() после чтения сработал точно.
        val pastTime = LocalDateTime.now().minusDays(1).truncatedTo(ChronoUnit.MICROS)
        val saved = repository.save(newTask(title = "t", createdAt = pastTime))

        val id = saved.id!!
        val updated = repository.updateStatus(id, TaskStatus.DONE)
        assertEquals(1, updated)

        val fetched = repository.findById(id)!!
        assertEquals(TaskStatus.DONE, fetched.status)
        assertTrue(fetched.updatedAt.isAfter(pastTime), "updated_at должен обновиться")
        assertEquals(pastTime, fetched.createdAt, "created_at не должен меняться при updateStatus")
    }

    @Test
    @DisplayName("updateStatus возвращает 0 для несуществующей задачи")
    fun updateStatusReturnsZeroWhenMissing() {
        assertEquals(0, repository.updateStatus(9999L, TaskStatus.DONE))
    }

    @Test
    @DisplayName("updateStatusAndFetch возвращает задачу с обновлёнными полями")
    fun updateStatusAndFetchReturnsUpdatedRow() {
        val pastTime = LocalDateTime.now().minusDays(1).truncatedTo(ChronoUnit.MICROS)
        val saved = repository.save(newTask(title = "t", createdAt = pastTime))

        val fetched = repository.updateStatusAndFetch(saved.id!!, TaskStatus.DONE)

        assertNotNull(fetched)
        assertEquals(TaskStatus.DONE, fetched!!.status)
        assertTrue(fetched.updatedAt.isAfter(pastTime))
    }

    @Test
    @DisplayName("updateStatusAndFetch возвращает null для несуществующей задачи")
    fun updateStatusAndFetchReturnsNullWhenMissing() {
        assertNull(repository.updateStatusAndFetch(9999L, TaskStatus.DONE))
    }

    @Test
    @DisplayName("deleteById удаляет задачу, возвращает число затронутых строк")
    fun deleteById() {
        val saved = repository.save(newTask())
        val id = saved.id!!
        assertEquals(1, repository.deleteById(id))
        assertNull(repository.findById(id))

        assertEquals(0, repository.deleteById(id))
    }

    @Test
    @DisplayName("findAll сортирует по createdAt DESC и поддерживает пагинацию")
    fun findAllSortsAndPaginates() {
        // Создаём три задачи с разными createdAt, чтобы проверить сортировку.
        val base = LocalDateTime.of(2026, 1, 1, 0, 0)
        repository.save(newTask(title = "oldest", createdAt = base))
        repository.save(newTask(title = "middle", createdAt = base.plusHours(1)))
        repository.save(newTask(title = "newest", createdAt = base.plusHours(2)))

        val firstPage = repository.findAll(page = 0, size = 2, status = null)
        assertEquals(listOf("newest", "middle"), firstPage.map { it.title })

        val secondPage = repository.findAll(page = 1, size = 2, status = null)
        assertEquals(listOf("oldest"), secondPage.map { it.title })
    }

    @Test
    @DisplayName("findAll фильтрует по статусу")
    fun findAllFiltersByStatus() {
        repository.save(newTask(title = "n1", status = TaskStatus.NEW))
        repository.save(newTask(title = "d1", status = TaskStatus.DONE))
        repository.save(newTask(title = "d2", status = TaskStatus.DONE))

        val done = repository.findAll(0, 10, TaskStatus.DONE)
        assertEquals(2, done.size)
        assertTrue(done.all { it.status == TaskStatus.DONE })

        val news = repository.findAll(0, 10, TaskStatus.NEW)
        assertEquals(1, news.size)
        assertEquals("n1", news.first().title)
    }

    @Test
    @DisplayName("pageOf возвращает items и total в одной транзакции")
    fun pageOfReturnsConsistentSlice() {
        repository.save(newTask(title = "a", status = TaskStatus.NEW))
        repository.save(newTask(title = "b", status = TaskStatus.DONE))
        repository.save(newTask(title = "c", status = TaskStatus.DONE))

        val (items, total) = repository.pageOf(0, 10, TaskStatus.DONE)
        assertEquals(2, items.size)
        assertEquals(2L, total)

        val (allItems, allTotal) = repository.pageOf(0, 1, null)
        assertEquals(1, allItems.size, "на страницу из 1 приходит один элемент")
        assertEquals(3L, allTotal, "total должен отражать всю таблицу, а не размер страницы")
    }

    @Test
    @DisplayName("CHECK-констрейнт на status блокирует невалидное значение в обход приложения")
    fun checkConstraintBlocksBadStatus() {
        val ex = assertThrows<DataIntegrityViolationException> {
            jdbcClient.sql(
                """
                INSERT INTO tasks (title, description, status, created_at, updated_at)
                VALUES ('t', null, 'WRONG_STATUS', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """.trimIndent()
            ).update()
        }
        // H2 и PG по-разному формулируют сообщение, поэтому проверяем имя констрейнта.
        assertTrue(
            (ex.message ?: "").contains("chk_tasks_status", ignoreCase = true) ||
                (ex.cause?.message ?: "").contains("chk_tasks_status", ignoreCase = true),
            "ожидалось нарушение именно chk_tasks_status"
        )
    }

    @Test
    @DisplayName("count считает все задачи или только по статусу")
    fun countTotalAndByStatus() {
        repository.save(newTask(status = TaskStatus.NEW))
        repository.save(newTask(status = TaskStatus.NEW))
        repository.save(newTask(status = TaskStatus.DONE))

        assertEquals(3L, repository.count(null))
        assertEquals(2L, repository.count(TaskStatus.NEW))
        assertEquals(1L, repository.count(TaskStatus.DONE))
        assertEquals(0L, repository.count(TaskStatus.CANCELLED))
    }
}
