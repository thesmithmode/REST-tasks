package com.example.tasks.dto

import com.example.tasks.model.TaskStatus
import jakarta.validation.constraints.NotNull

/**
 * Тело запроса `PATCH /api/tasks/{id}/status`.
 *
 * По ТЗ разрешено менять только статус, поэтому в DTO одно поле.
 * `@NotNull` на случай, если пришёл JSON `{"status": null}` —
 * Jackson десериализует такое в null, а валидация это отловит.
 * Неизвестное значение enum (например, "FOO") даст
 * HttpMessageNotReadableException и 400 в обработчике.
 */
data class UpdateTaskStatusRequest(
    @field:NotNull(message = "status обязателен")
    val status: TaskStatus?,
)
