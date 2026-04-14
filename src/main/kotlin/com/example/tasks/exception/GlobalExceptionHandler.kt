package com.example.tasks.exception

import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.core.convert.ConversionFailedException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import java.time.LocalDateTime

/**
 * Единая точка формирования ошибочных ответов API.
 *
 * Формат тела: `{ timestamp, status, code, message, errors? }`. Поле
 * `code` — короткое машинное имя; `errors` присутствует только в
 * валидационных ошибках и описывает конкретные проблемные поля.
 */
@RestControllerAdvice
class GlobalExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(TaskNotFoundException::class)
    fun handleNotFound(ex: TaskNotFoundException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.NOT_FOUND)
            .body(ErrorResponse.of(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", ex.message))

    /**
     * Валидация @Valid @RequestBody. Собираем все ошибки полей в список,
     * чтобы клиент за один запрос увидел все проблемы.
     */
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleBodyValidation(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> {
        val fieldErrors = ex.bindingResult.fieldErrors.map {
            FieldError(it.field, it.defaultMessage ?: "некорректное значение")
        }
        return ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse.of(
                status = HttpStatus.BAD_REQUEST,
                code = "VALIDATION_ERROR",
                message = "Ошибка валидации запроса",
                errors = fieldErrors,
            ))
    }

    /**
     * Валидация @Validated на параметрах запроса (page, size): ловится
     * как ConstraintViolationException.
     */
    @ExceptionHandler(ConstraintViolationException::class)
    fun handleParamValidation(ex: ConstraintViolationException): ResponseEntity<ErrorResponse> {
        val fieldErrors = ex.constraintViolations.map {
            FieldError(it.propertyPath.toString(), it.message)
        }
        return ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse.of(
                status = HttpStatus.BAD_REQUEST,
                code = "VALIDATION_ERROR",
                message = "Ошибка валидации параметров",
                errors = fieldErrors,
            ))
    }

    /**
     * Отсутствующий обязательный @RequestParam — по ТЗ page/size обязательны.
     */
    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun handleMissingParam(ex: MissingServletRequestParameterException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse.of(
                status = HttpStatus.BAD_REQUEST,
                code = "MISSING_PARAMETER",
                message = "Отсутствует обязательный параметр: ${ex.parameterName}",
            ))

    /**
     * Невалидный JSON или неизвестное значение enum в теле запроса
     * (например, {"status": "FOO"}).
     */
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadable(ex: HttpMessageNotReadableException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse.of(
                status = HttpStatus.BAD_REQUEST,
                code = "MALFORMED_REQUEST",
                message = "Невалидное тело запроса",
            ))

    /**
     * Неверный тип path/query-параметра: например, ?status=FOO превращается
     * MethodArgumentTypeMismatchException (обёртка над ConversionFailedException).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class, ConversionFailedException::class)
    fun handleTypeMismatch(ex: Exception): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse.of(
                status = HttpStatus.BAD_REQUEST,
                code = "INVALID_PARAMETER",
                message = "Некорректное значение параметра",
            ))

    /**
     * Последний рубеж: любая необработанная ошибка — 500. Логируем со
     * стеком, клиенту отдаём нейтральное сообщение без внутренних деталей.
     */
    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ErrorResponse> {
        log.error("Необработанная ошибка при обслуживании запроса", ex)
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ErrorResponse.of(
                status = HttpStatus.INTERNAL_SERVER_ERROR,
                code = "INTERNAL_ERROR",
                message = "Внутренняя ошибка сервера",
            ))
    }
}

data class ErrorResponse(
    val timestamp: LocalDateTime,
    val status: Int,
    val code: String,
    val message: String,
    val errors: List<FieldError>? = null,
) {
    companion object {
        fun of(
            status: HttpStatus,
            code: String,
            message: String?,
            errors: List<FieldError>? = null,
        ): ErrorResponse = ErrorResponse(
            timestamp = LocalDateTime.now(),
            status = status.value(),
            code = code,
            message = message ?: status.reasonPhrase,
            errors = errors,
        )
    }
}

data class FieldError(val field: String, val message: String)
