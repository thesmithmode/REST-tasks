package com.example.tasks.dto

import org.springframework.http.HttpStatus
import java.time.LocalDateTime

/**
 * Единый формат ответа на ошибочные запросы.
 *
 * Поля:
 *  - `timestamp` — когда сервер сформировал ошибку (ISO-8601);
 *  - `status` — HTTP-код ответа, продублирован для удобства логирования;
 *  - `code` — короткое машинное имя ошибки (стабильный контракт для клиентов);
 *  - `message` — человекочитаемое описание;
 *  - `errors` — детализация по полям, заполняется только для валидационных
 *    ошибок (`VALIDATION_ERROR`).
 *
 * Живёт в `dto/`, а не в `exception/`, потому что это часть публичного
 * API-контракта, а не деталь реализации обработки исключений.
 */
data class ErrorResponse(
    val timestamp: LocalDateTime,
    val status: Int,
    val code: String,
    val message: String,
    val errors: List<FieldError>? = null,
) {
    companion object {
        /**
         * Собирает стандартный ErrorResponse. Таймстамп передаётся
         * извне (формируется в advice через инжектированный Clock):
         * тесты на формат ошибки должны быть детерминированными,
         * а `LocalDateTime.now()` из библиотечного кода это ломает.
         */
        fun of(
            timestamp: LocalDateTime,
            status: HttpStatus,
            code: String,
            message: String?,
            errors: List<FieldError>? = null,
        ): ErrorResponse = ErrorResponse(
            timestamp = timestamp,
            status = status.value(),
            code = code,
            message = message ?: status.reasonPhrase,
            errors = errors,
        )
    }
}

data class FieldError(val field: String, val message: String)
