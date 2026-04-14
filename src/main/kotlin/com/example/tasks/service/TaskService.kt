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
import reactor.core.scheduler.Schedulers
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
 * Scheduler и Clock инжектируются (с дефолтами) — так их легко
 * подменить в тестах и сделать результат детерминированным.
 */
@Service
class TaskService(
    private val repository: TaskRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val jdbcScheduler: Scheduler = Schedulers.boundedElastic(),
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
        // fromCallable допускает null → Mono становится empty;
        // switchIfEmpty превращает отсутствие в ошибку 404.
        .fromCallable { repository.findById(id) }
        .subscribeOn(jdbcScheduler)
        .switchIfEmpty(Mono.error { TaskNotFoundException(id) })
        // После switchIfEmpty значение гарантированно не-null, но Kotlin
        // этого не выводит из Mono<Task?>, поэтому приводим явно.
        .map { TaskResponse.from(it!!) }

    fun getTasks(page: Int, size: Int, status: TaskStatus?): Mono<PageResponse<TaskResponse>> = Mono
        .fromCallable {
            // Один вызов подписки, но два SQL-запроса подряд — это ок
            // для пагинации (нужны и страница, и общий счётчик).
            val items = repository.findAll(page, size, status).map(TaskResponse::from)
            val total = repository.count(status)
            PageResponse.of(items, page, size, total)
        }
        .subscribeOn(jdbcScheduler)

    fun updateStatus(id: Long, request: UpdateTaskStatusRequest): Mono<TaskResponse> {
        // Валидация @NotNull на request.status уже сработала в контроллере,
        // но на уровне типов Kotlin поле осталось nullable — явный cast
        // избавляет от двойной проверки ниже по коду.
        val newStatus = requireNotNull(request.status) { "status обязателен" }
        return Mono
            .fromCallable { repository.updateStatus(id, newStatus) }
            .subscribeOn(jdbcScheduler)
            .flatMap { updated ->
                if (updated == 0) {
                    Mono.error(TaskNotFoundException(id))
                } else {
                    // Повторное чтение нужно, чтобы отдать клиенту актуальные
                    // createdAt/updatedAt после UPDATE с CURRENT_TIMESTAMP.
                    Mono.fromCallable { repository.findById(id) }
                        .subscribeOn(jdbcScheduler)
                        .switchIfEmpty(Mono.error { TaskNotFoundException(id) })
                        .map { TaskResponse.from(it!!) }
                }
            }
    }

    fun deleteTask(id: Long): Mono<Void> = Mono
        .fromCallable { repository.deleteById(id) }
        .subscribeOn(jdbcScheduler)
        .flatMap { deleted ->
            if (deleted == 0) Mono.error(TaskNotFoundException(id)) else Mono.empty()
        }
}
