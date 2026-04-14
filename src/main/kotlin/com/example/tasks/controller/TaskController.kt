package com.example.tasks.controller

import com.example.tasks.dto.CreateTaskRequest
import com.example.tasks.dto.PageResponse
import com.example.tasks.dto.TaskResponse
import com.example.tasks.dto.UpdateTaskStatusRequest
import com.example.tasks.model.TaskStatus
import com.example.tasks.service.TaskService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import reactor.core.publisher.Mono

/**
 * REST-контроллер каталога задач.
 *
 * Методы возвращают [Mono] — Spring Web MVC разворачивает реактивные
 * типы через async servlet, поэтому поток Tomcat не блокируется на
 * JDBC-вызовах в сервисе. Валидация тел запросов — через [Valid] +
 * Jakarta Bean Validation, валидация параметров — через [Validated]
 * на уровне класса в связке с [Min]/[Max] на параметрах.
 */
@RestController
@RequestMapping("/api/tasks")
@Validated
class TaskController(private val service: TaskService) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: CreateTaskRequest): Mono<TaskResponse> =
        service.createTask(request)

    @GetMapping
    fun list(
        // page/size обязательны по ТЗ (required=true — дефолт у @RequestParam).
        // @Min защищает от отрицательных значений.
        // @Max на page и size закрывает два разных вектора DoS:
        //   * size=1000000 → сервис попытается отдать гигантский JSON;
        //   * page=Int.MAX_VALUE → OFFSET = 2^31 * size, план PG деградирует
        //     до sequential scan таблицы.
        @RequestParam @Min(0) @Max(MAX_PAGE_NUMBER) page: Int,
        @RequestParam @Min(1) @Max(MAX_PAGE_SIZE) size: Int,
        @RequestParam(required = false) status: TaskStatus?,
    ): Mono<PageResponse<TaskResponse>> = service.getTasks(page, size, status)

    @GetMapping("/{id}")
    fun getById(@PathVariable id: Long): Mono<TaskResponse> =
        service.getTaskById(id)

    @PatchMapping("/{id}/status")
    fun updateStatus(
        @PathVariable id: Long,
        @Valid @RequestBody request: UpdateTaskStatusRequest,
    ): Mono<TaskResponse> = service.updateStatus(id, request)

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): Mono<ResponseEntity<Void>> =
        // 204 No Content по ТЗ: thenReturn подставляет константное значение
        // после завершения Mono<Void> — дешевле и чище, чем fromCallable.
        service.deleteTask(id).thenReturn(ResponseEntity.noContent().build())

    private companion object {
        // @Max/@Min принимают long (примитив в Java-аннотации), поэтому
        // константы тоже Long — иначе Kotlin не пропустит ссылку.

        /** Максимум элементов на страницу; защита от выгрузки гигантских выборок. */
        const val MAX_PAGE_SIZE = 100L

        /** Максимум номер страницы; защита от OFFSET-сканов больших таблиц. */
        const val MAX_PAGE_NUMBER = 100_000L
    }
}
