package com.example.tasks.model

import java.time.LocalDateTime

/**
 * Доменная модель задачи.
 *
 * Представляет одну строку таблицы `tasks` и используется как внутренний
 * тип между слоями repository ↔ service. Наружу (в контроллер / HTTP)
 * отдаются DTO — это отделяет хранимое представление от API.
 */
data class Task(
    val id: Long?,
    val title: String,
    val description: String?,
    val status: TaskStatus,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
)
