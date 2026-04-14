package com.example.tasks.service

import com.example.tasks.dto.CreateTaskRequest
import com.example.tasks.dto.PageResponse
import com.example.tasks.dto.TaskResponse
import com.example.tasks.dto.UpdateTaskStatusRequest
import com.example.tasks.exception.TaskNotFoundException
import com.example.tasks.model.Task
import com.example.tasks.model.TaskStatus
import com.example.tasks.repository.TaskRepository
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono
import reactor.core.scheduler.Scheduler
import java.time.Clock
import java.time.LocalDateTime

/**
 * Сервисный слой.
 *
 * По ТЗ все публичные методы возвращают Reactor-типы. Репозиторий на
 * JdbcClient блокирующий, поэтому каждый вызов заворачивается в
 * Mono.fromCallable(...).subscribeOn(boundedElastic()) — это
 * стандартный рецепт «блокирующий IO в реактивном конвейере», и он
 * гарантирует, что блокировка не попадёт на event loop.
 *
 * Clock и Scheduler инжектируются бинами из ApplicationConfig — так
 * тесты могут подменить их на Clock.fixed / Schedulers.immediate()
 * и получить детерминированный результат без привязки к системным
 * часам и реальному пулу потоков.
 */
@Service
class TaskService(
    private val repository: TaskRepository,
    private val clock: Clock,
    private val jdbcScheduler: Scheduler,
) {

    fun createTask(request: CreateTaskRequest): Mono<TaskResponse> = Mono
        .fromCallable {
            val now = LocalDateTime.now(clock)
            val task = Task(
                id = null,
                title = request.title,
                description = request.description,
                status = TaskStatus.NEW,
                createdAt = now,
                updatedAt = now,
            )
            repository.save(task)
        }
        .subscribeOn(jdbcScheduler)
        .map(TaskResponse::from)

    fun getTaskById(id: Long): Mono<TaskResponse> = Mono
        // `?: throw` превращает отсутствие задачи в ошибку ещё внутри
        // блокирующего callable — Reactor упакует её в Mono.error.
        // Так мы избегаем возни с Mono<Task?> и `!!` после switchIfEmpty.
        .fromCallable { repository.findById(id) ?: throw TaskNotFoundException(id) }
        .subscribeOn(jdbcScheduler)
        .map(TaskResponse::from)

    fun getTasks(page: Int, size: Int, status: TaskStatus?): Mono<PageResponse<TaskResponse>> = Mono
        // pageOf внутри — @Transactional(readOnly=true), поэтому SELECT
        // страницы и SELECT COUNT(*) видят одинаковый снапшот БД
        // и возвращаемый PageResponse всегда согласован.
        .fromCallable {
            val (tasks, total) = repository.pageOf(page, size, status)
            PageResponse.of(tasks.map(TaskResponse::from), page, size, total)
        }
        .subscribeOn(jdbcScheduler)

    fun updateStatus(id: Long, request: UpdateTaskStatusRequest): Mono<TaskResponse> {
        // Инвариант: через контроллер сюда попадает только request с
        // ненулевым status (@Valid + @NotNull). requireNotNull — явная
        // защита от программной ошибки, если сервис вызовут из другого
        // места в обход валидации; fails fast с понятным сообщением.
        val newStatus = requireNotNull(request.status) { "status обязателен" }
        return Mono
            // updateStatusAndFetch атомарен на уровне БД (@Transactional):
            // UPDATE и SELECT идут в одной транзакции, поэтому гонка с
            // параллельным DELETE/UPDATE этой же строки исключена —
            // строка залочена до commit.
            .fromCallable {
                repository.updateStatusAndFetch(id, newStatus)
                    ?: throw TaskNotFoundException(id)
            }
            .subscribeOn(jdbcScheduler)
            .map(TaskResponse::from)
    }

    fun deleteTask(id: Long): Mono<Void> = Mono
        .fromCallable { repository.deleteById(id) }
        .subscribeOn(jdbcScheduler)
        .flatMap { deleted ->
            if (deleted == 0) Mono.error(TaskNotFoundException(id)) else Mono.empty()
        }
}
