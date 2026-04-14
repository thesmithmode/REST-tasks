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
 * Методы возвращают Mono<...> — Spring Web MVC умеет разворачивать
 * реактивные типы через async servlet, так что event-loop Jetty/Tomcat
 * не блокируется. Валидация тел запросов — через @Valid + Jakarta
 * Bean Validation, валидация параметров запроса — через @Validated +
 * @Min на уровне класса.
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
        // @Min защищает от отрицательных значений, @Max(100) на size —
        // от DoS вида ?size=1000000, который заставил бы сервис выгрузить
        // гигантский набор строк, съесть память и забить сеть.
        @RequestParam @Min(0) page: Int,
        @RequestParam @Min(1) @Max(MAX_PAGE_SIZE) size: Int,
        @RequestParam(required = false) status: TaskStatus?,
    ): Mono<PageResponse<TaskResponse>> = service.getTasks(page, size, status)

    private companion object {
        const val MAX_PAGE_SIZE = 100L
    }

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
        // 204 No Content по ТЗ: возвращаем ResponseEntity из then, чтобы
        // Mono<Void> от сервиса превратился в корректный статус без тела.
        service.deleteTask(id).then(Mono.fromCallable {
            ResponseEntity.noContent().build<Void>()
        })
}
