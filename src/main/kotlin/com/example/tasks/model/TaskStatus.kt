package com.example.tasks.model

/**
 * Возможные статусы задачи из ТЗ.
 *
 * Строковые имена enum'а совпадают со значениями, хранимыми в колонке
 * `status` таблицы `tasks`, — это позволяет маппить значения без
 * дополнительного конвертера.
 */
enum class TaskStatus {
    NEW,
    IN_PROGRESS,
    DONE,
    CANCELLED,
}
