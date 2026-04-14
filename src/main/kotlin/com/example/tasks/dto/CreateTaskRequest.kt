package com.example.tasks.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/**
 * Тело запроса `POST /api/tasks`.
 *
 * Валидация по ТЗ: `title` обязателен и длиной 3–100 символов.
 * Для `description` добавлено разумное ограничение сверху, чтобы в БД
 * точно не попала строка длиннее колонки (VARCHAR(1000)).
 */
data class CreateTaskRequest(
    @field:NotBlank(message = "title не должен быть пустым")
    @field:Size(min = 3, max = 100, message = "длина title должна быть от 3 до 100 символов")
    val title: String,

    @field:Size(max = 1000, message = "длина description не должна превышать 1000 символов")
    val description: String?,
)
