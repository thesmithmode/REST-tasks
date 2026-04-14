package com.example.tasks.dto

import com.example.tasks.model.Task
import com.example.tasks.model.TaskStatus
import java.time.LocalDateTime

/**
 * Ответ API с представлением задачи. Плоская проекция [Task]
 * без поля `id: Long?` — в ответе id всегда известен.
 */
data class TaskResponse(
    val id: Long,
    val title: String,
    val description: String?,
    val status: TaskStatus,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
) {
    companion object {
        fun from(task: Task): TaskResponse = TaskResponse(
            id = requireNotNull(task.id) { "id сохранённой задачи не может быть null" },
            title = task.title,
            description = task.description,
            status = task.status,
            createdAt = task.createdAt,
            updatedAt = task.updatedAt,
        )
    }
}
