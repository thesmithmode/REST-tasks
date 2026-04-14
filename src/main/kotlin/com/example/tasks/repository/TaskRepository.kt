package com.example.tasks.repository

import com.example.tasks.model.Task
import com.example.tasks.model.TaskStatus
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet

/**
 * Слой доступа к данным для сущности Task.
 *
 * По ТЗ — строго native SQL и JdbcClient, без ORM. Все методы
 * блокирующие; асинхронность обеспечивается слоем выше (сервисом
 * через Reactor + `Schedulers.boundedElastic()`).
 *
 * SQL-константы вынесены в companion object — так их проще читать
 * и переиспользовать в тестах при необходимости.
 */
@Repository
class TaskRepository(private val jdbcClient: JdbcClient) {

    /**
     * Вставляет новую задачу и возвращает её с присвоенным идентификатором.
     *
     * Используем KeyHolder вместо `INSERT ... RETURNING id`: такой
     * вариант работает и в H2, и в PostgreSQL без различий в SQL.
     */
    fun save(task: Task): Task {
        val keyHolder = GeneratedKeyHolder()
        jdbcClient.sql(SQL_INSERT)
            .param("title", task.title)
            .param("description", task.description)
            .param("status", task.status.name)
            .param("createdAt", task.createdAt)
            .param("updatedAt", task.updatedAt)
            .update(keyHolder, "id")
        val generatedId = requireNotNull(keyHolder.key?.toLong()) {
            "БД не вернула сгенерированный id для INSERT в tasks"
        }
        return task.copy(id = generatedId)
    }

    fun findById(id: Long): Task? =
        jdbcClient.sql(SQL_FIND_BY_ID)
            .param("id", id)
            .query(ROW_MAPPER)
            .optional()
            .orElse(null)

    /**
     * Страница задач с опциональным фильтром по статусу и сортировкой
     * по createdAt DESC.
     *
     * WHERE собирается динамически из двух веток, а не через «магию»
     * вида `WHERE (:status IS NULL OR status = :status)`: разные
     * планы выполнения, да и читать такой SQL тяжелее.
     */
    fun findAll(page: Int, size: Int, status: TaskStatus?): List<Task> {
        val offset = page.toLong() * size
        val spec = jdbcClient.sql(if (status == null) SQL_FIND_ALL else SQL_FIND_ALL_BY_STATUS)
            .param("limit", size)
            .param("offset", offset)
        if (status != null) {
            spec.param("status", status.name)
        }
        return spec.query(ROW_MAPPER).list()
    }

    /**
     * Общее число задач для расчёта totalElements/totalPages.
     * Отдельный запрос, т.к. LIMIT в основном запросе обрезает данные.
     */
    /**
     * Страница задач + общее число — один запрос на уровне сервиса.
     *
     * Оба SQL идут внутри одной readOnly-транзакции, поэтому `items`
     * и `total` гарантированно консистентны: конкурентный INSERT/DELETE
     * либо целиком попадёт в снапшот транзакции, либо не попадёт вовсе.
     * Это важно на пагинации: иначе клиент мог получить 10 элементов
     * и `totalElements = 9`, что выглядит как баг интерфейса.
     *
     * Возвращаем [Pair] намеренно — data-класс ради одной пары
     * использованной в единственном месте был бы шумом.
     */
    @Transactional(readOnly = true)
    fun pageOf(page: Int, size: Int, status: TaskStatus?): Pair<List<Task>, Long> =
        findAll(page, size, status) to count(status)

    fun count(status: TaskStatus?): Long {
        val spec = jdbcClient.sql(if (status == null) SQL_COUNT_ALL else SQL_COUNT_BY_STATUS)
        if (status != null) {
            spec.param("status", status.name)
        }
        return spec.query(Long::class.java).single()
    }

    /**
     * Меняет статус и одновременно обновляет updated_at прямо в SQL
     * (CURRENT_TIMESTAMP), чтобы это был атомарный шаг БД и чтобы
     * не полагаться на часы приложения в этом месте.
     *
     * Возвращает число изменённых строк: 0 означает, что задачи с
     * таким id не существует, — это сервис превращает в 404.
     */
    fun updateStatus(id: Long, status: TaskStatus): Int =
        jdbcClient.sql(SQL_UPDATE_STATUS)
            .param("id", id)
            .param("status", status.name)
            .update()

    /**
     * Атомарно обновляет статус и возвращает актуальную задачу.
     *
     * @Transactional гарантирует, что UPDATE и последующий SELECT идут
     * в одной транзакции БД: конкурентный DELETE или UPDATE этой же
     * строки из другой транзакции будет заблокирован (строка залочена
     * нашим UPDATE до commit), а значит второй SELECT увидит именно
     * те значения, которые мы только что записали.
     *
     * Возвращает null, если задачи с таким id нет — UPDATE не затронул
     * ни одной строки.
     */
    @Transactional
    fun updateStatusAndFetch(id: Long, status: TaskStatus): Task? {
        if (updateStatus(id, status) == 0) return null
        return findById(id)
    }

    fun deleteById(id: Long): Int =
        jdbcClient.sql(SQL_DELETE_BY_ID)
            .param("id", id)
            .update()

    private companion object {
        const val SQL_INSERT = """
            INSERT INTO tasks (title, description, status, created_at, updated_at)
            VALUES (:title, :description, :status, :createdAt, :updatedAt)
        """

        const val SQL_FIND_BY_ID = """
            SELECT id, title, description, status, created_at, updated_at
            FROM tasks
            WHERE id = :id
        """

        const val SQL_FIND_ALL = """
            SELECT id, title, description, status, created_at, updated_at
            FROM tasks
            ORDER BY created_at DESC
            LIMIT :limit OFFSET :offset
        """

        const val SQL_FIND_ALL_BY_STATUS = """
            SELECT id, title, description, status, created_at, updated_at
            FROM tasks
            WHERE status = :status
            ORDER BY created_at DESC
            LIMIT :limit OFFSET :offset
        """

        const val SQL_COUNT_ALL = "SELECT COUNT(*) FROM tasks"

        const val SQL_COUNT_BY_STATUS = "SELECT COUNT(*) FROM tasks WHERE status = :status"

        const val SQL_UPDATE_STATUS = """
            UPDATE tasks
            SET status = :status,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id
        """

        const val SQL_DELETE_BY_ID = "DELETE FROM tasks WHERE id = :id"

        val ROW_MAPPER: RowMapper<Task> = RowMapper { rs: ResultSet, _ ->
            Task(
                id = rs.getLong("id"),
                title = rs.getString("title"),
                description = rs.getString("description"),
                status = TaskStatus.valueOf(rs.getString("status")),
                createdAt = rs.getTimestamp("created_at").toLocalDateTime(),
                updatedAt = rs.getTimestamp("updated_at").toLocalDateTime(),
            )
        }
    }
}
