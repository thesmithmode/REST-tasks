package com.example.tasks.service

import com.example.tasks.dto.CreateTaskRequest
import com.example.tasks.dto.UpdateTaskStatusRequest
import com.example.tasks.exception.TaskNotFoundException
import com.example.tasks.model.Task
import com.example.tasks.model.TaskStatus
import com.example.tasks.repository.TaskRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import reactor.core.scheduler.Schedulers
import reactor.test.StepVerifier
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Unit-тесты сервисного слоя.
 *
 * Репозиторий замокан MockK, таймер и планировщик — детерминированные
 * (Clock.fixed и Schedulers.immediate()), поэтому тесты не зависят
 * от реального времени и потоков.
 */
class TaskServiceTest {

    private val repository: TaskRepository = mockk()
    private val fixedInstant: Instant = Instant.parse("2026-03-26T12:00:00Z")
    private val clock: Clock = Clock.fixed(fixedInstant, ZoneOffset.UTC)
    private val service = TaskService(
        repository = repository,
        clock = clock,
        jdbcScheduler = Schedulers.immediate(),
    )

    private val now: LocalDateTime = LocalDateTime.ofInstant(fixedInstant, ZoneOffset.UTC)

    private fun sampleTask(
        id: Long? = 1L,
        title: String = "Prepare report",
        description: String? = "Monthly financial report",
        status: TaskStatus = TaskStatus.NEW,
        createdAt: LocalDateTime = now,
        updatedAt: LocalDateTime = now,
    ) = Task(id, title, description, status, createdAt, updatedAt)

    @Test
    @DisplayName("createTask сохраняет задачу со статусом NEW и текущим временем")
    fun createTask_savesWithNewStatusAndCurrentTime() {
        val request = CreateTaskRequest(title = "Prepare report", description = "Monthly financial report")
        // Репозиторий эмулирует поведение БД: возвращает копию с присвоенным id.
        every { repository.save(any()) } answers { firstArg<Task>().copy(id = 1L) }

        StepVerifier.create(service.createTask(request))
            .assertNext { response ->
                assertEquals(1L, response.id)
                assertEquals("Prepare report", response.title)
                assertEquals("Monthly financial report", response.description)
                assertEquals(TaskStatus.NEW, response.status)
                assertEquals(now, response.createdAt)
                assertEquals(now, response.updatedAt)
            }
            .verifyComplete()

        verify(exactly = 1) {
            repository.save(match {
                it.id == null &&
                    it.title == "Prepare report" &&
                    it.status == TaskStatus.NEW &&
                    it.createdAt == now &&
                    it.updatedAt == now
            })
        }
    }

    @Test
    @DisplayName("getTaskById возвращает задачу при наличии")
    fun getTaskById_returnsTask() {
        every { repository.findById(1L) } returns sampleTask(id = 1L)

        StepVerifier.create(service.getTaskById(1L))
            .assertNext { assertEquals(1L, it.id) }
            .verifyComplete()
    }

    @Test
    @DisplayName("getTaskById бросает TaskNotFoundException при отсутствии задачи")
    fun getTaskById_throwsWhenMissing() {
        every { repository.findById(42L) } returns null

        StepVerifier.create(service.getTaskById(42L))
            .expectError(TaskNotFoundException::class.java)
            .verify()
    }

    @Test
    @DisplayName("updateStatus меняет статус и возвращает актуальную задачу")
    fun updateStatus_updatesAndReturnsActual() {
        // updateStatusAndFetch — одна транзакция, сервис не разбивает
        // её на две подписки, поэтому и мок один.
        val updatedAt = now.plusMinutes(5)
        every { repository.updateStatusAndFetch(1L, TaskStatus.DONE) } returns
            sampleTask(id = 1L, status = TaskStatus.DONE, updatedAt = updatedAt)

        StepVerifier.create(service.updateStatus(1L, UpdateTaskStatusRequest(TaskStatus.DONE)))
            .assertNext { response ->
                assertEquals(TaskStatus.DONE, response.status)
                assertEquals(updatedAt, response.updatedAt)
            }
            .verifyComplete()
    }

    @Test
    @DisplayName("updateStatus кидает TaskNotFoundException, если строки нет")
    fun updateStatus_throwsWhenMissing() {
        every { repository.updateStatusAndFetch(99L, TaskStatus.DONE) } returns null

        StepVerifier.create(service.updateStatus(99L, UpdateTaskStatusRequest(TaskStatus.DONE)))
            .expectError(TaskNotFoundException::class.java)
            .verify()

        // Отдельного findById быть не должно — атомарная операция его не использует.
        verify(exactly = 0) { repository.findById(any()) }
    }

    @Test
    @DisplayName("deleteTask завершается пустым Mono при успешном удалении")
    fun deleteTask_completesEmptyOnSuccess() {
        every { repository.deleteById(1L) } returns 1

        StepVerifier.create(service.deleteTask(1L))
            .verifyComplete()
    }

    @Test
    @DisplayName("deleteTask кидает TaskNotFoundException при отсутствии задачи")
    fun deleteTask_throwsWhenMissing() {
        every { repository.deleteById(99L) } returns 0

        StepVerifier.create(service.deleteTask(99L))
            .expectError(TaskNotFoundException::class.java)
            .verify()
    }

    @Test
    @DisplayName("getTasks без фильтра возвращает страницу и правильно считает totalPages")
    fun getTasks_returnsPageWithoutFilter() {
        every { repository.findAll(0, 10, null) } returns listOf(sampleTask(1L), sampleTask(2L))
        every { repository.count(null) } returns 2L

        StepVerifier.create(service.getTasks(0, 10, null))
            .assertNext { page ->
                assertEquals(2, page.content.size)
                assertEquals(0, page.page)
                assertEquals(10, page.size)
                assertEquals(2L, page.totalElements)
                assertEquals(1, page.totalPages)
            }
            .verifyComplete()
    }

    @Test
    @DisplayName("getTasks с фильтром по статусу передаёт status в репозиторий")
    fun getTasks_passesStatusFilter() {
        every { repository.findAll(1, 5, TaskStatus.DONE) } returns
            listOf(sampleTask(id = 3L, status = TaskStatus.DONE))
        every { repository.count(TaskStatus.DONE) } returns 11L

        StepVerifier.create(service.getTasks(1, 5, TaskStatus.DONE))
            .assertNext { page ->
                assertEquals(1, page.content.size)
                assertEquals(TaskStatus.DONE, page.content.first().status)
                assertEquals(1, page.page)
                assertEquals(5, page.size)
                assertEquals(11L, page.totalElements)
                // 11 элементов по 5 на страницу → 3 страницы (0, 1, 2).
                assertEquals(3, page.totalPages)
            }
            .verifyComplete()

        verify(exactly = 1) { repository.findAll(1, 5, TaskStatus.DONE) }
        verify(exactly = 1) { repository.count(TaskStatus.DONE) }
    }
}
