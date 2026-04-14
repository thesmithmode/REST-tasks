package com.example.tasks.exception

/**
 * Бросается сервисом, когда задачи с указанным id не существует.
 * Глобальный обработчик транслирует это в 404 Not Found.
 */
class TaskNotFoundException(id: Long) : RuntimeException("Задача с id=$id не найдена")
