package com.example.tasks.exception

import com.example.tasks.dto.ErrorResponse
import com.example.tasks.dto.FieldError
import com.fasterxml.jackson.databind.exc.InvalidFormatException
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.core.convert.ConversionFailedException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.NoHandlerFoundException
import java.time.Clock
import java.time.LocalDateTime

/**
 * Единая точка формирования ошибочных ответов API.
 *
 * Формат тела описан в [ErrorResponse]: `{ timestamp, status, code,
 * message, errors? }`. Поле `code` — стабильный машинный идентификатор
 * для клиента (короткое имя без пробелов), `errors` заполняется только
 * для валидационных ошибок и указывает конкретные сломанные поля.
 *
 * [Clock] инжектируется ради тестируемости формата: в юнит-тестах
 * подставляется [Clock.fixed] и таймстамп в ответе становится
 * детерминированным. В проде — системные часы (автоконфигурация Boot
 * добавляет бин `Clock.systemDefaultZone()` при его отсутствии,
 * но мы создаём свой на случай, если кто-то захочет сменить зону).
 */
@RestControllerAdvice
class GlobalExceptionHandler(private val clock: Clock) {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(TaskNotFoundException::class)
    fun handleNotFound(ex: TaskNotFoundException): ResponseEntity<ErrorResponse> =
        errorResponse(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", ex.message)

    /**
     * Валидация @Valid @RequestBody: собираем все ошибки полей в
     * один список, чтобы клиент за один запрос увидел все проблемы.
     */
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleBodyValidation(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> {
        val fieldErrors = ex.bindingResult.fieldErrors.map {
            FieldError(it.field, it.defaultMessage ?: "некорректное значение")
        }
        return errorResponse(
            status = HttpStatus.BAD_REQUEST,
            code = "VALIDATION_ERROR",
            message = "Ошибка валидации запроса",
            errors = fieldErrors,
        )
    }

    /**
     * Валидация @Validated на параметрах запроса (page, size): ловится
     * как ConstraintViolationException.
     */
    @ExceptionHandler(ConstraintViolationException::class)
    fun handleParamValidation(ex: ConstraintViolationException): ResponseEntity<ErrorResponse> {
        val fieldErrors = ex.constraintViolations.map {
            // propertyPath у метода выглядит как `list.page` — берём
            // последний сегмент, клиенту интересно имя параметра, а
            // не метод контроллера.
            FieldError(it.propertyPath.toString().substringAfterLast('.'), it.message)
        }
        return errorResponse(
            status = HttpStatus.BAD_REQUEST,
            code = "VALIDATION_ERROR",
            message = "Ошибка валидации параметров",
            errors = fieldErrors,
        )
    }

    /**
     * Отсутствующий обязательный @RequestParam — по ТЗ page/size обязательны.
     */
    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun handleMissingParam(ex: MissingServletRequestParameterException): ResponseEntity<ErrorResponse> =
        errorResponse(
            status = HttpStatus.BAD_REQUEST,
            code = "MISSING_PARAMETER",
            message = "Отсутствует обязательный параметр: ${ex.parameterName}",
        )

    /**
     * Ошибки разбора тела запроса.
     *
     * Разделяем два случая:
     *   * Jackson не смог сконвертировать конкретное поле (неизвестный
     *     enum, число вместо строки и т.п.) — причина InvalidFormatException
     *     или MismatchedInputException с непустым path. Возвращаем
     *     VALIDATION_ERROR с полем, чтобы клиент понимал, что именно
     *     чинить. Для enum-полей дополнительно перечисляем допустимые
     *     значения — экономия поддержки.
     *   * Всё остальное (обрыв JSON, неожиданный токен) — MALFORMED_REQUEST.
     */
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadable(ex: HttpMessageNotReadableException): ResponseEntity<ErrorResponse> {
        val cause = ex.cause
        if (cause is MismatchedInputException && cause.path.isNotEmpty()) {
            val field = cause.path.joinToString(".") { it.fieldName ?: "?" }
            val detail = buildFieldErrorDetail(cause)
            return errorResponse(
                status = HttpStatus.BAD_REQUEST,
                code = "VALIDATION_ERROR",
                message = "Ошибка валидации запроса",
                errors = listOf(FieldError(field, detail)),
            )
        }
        return errorResponse(
            status = HttpStatus.BAD_REQUEST,
            code = "MALFORMED_REQUEST",
            message = "Невалидное тело запроса",
        )
    }

    /**
     * Неверный тип path/query-параметра: например, `?status=FOO` превращается
     * в [MethodArgumentTypeMismatchException] (обёртка над [ConversionFailedException]).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class, ConversionFailedException::class)
    fun handleTypeMismatch(ex: Exception): ResponseEntity<ErrorResponse> {
        val paramName = (ex as? MethodArgumentTypeMismatchException)?.name
        val message = paramName
            ?.let { "Некорректное значение параметра: $it" }
            ?: "Некорректное значение параметра"
        return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", message)
    }

    /** Запрос пришёл на несуществующий путь. */
    @ExceptionHandler(NoHandlerFoundException::class)
    fun handleNotFoundRoute(ex: NoHandlerFoundException): ResponseEntity<ErrorResponse> =
        errorResponse(
            status = HttpStatus.NOT_FOUND,
            code = "ROUTE_NOT_FOUND",
            message = "Ресурс не найден: ${ex.httpMethod} ${ex.requestURL}",
        )

    /** Метод HTTP не поддерживается для этого пути. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotAllowed(ex: HttpRequestMethodNotSupportedException): ResponseEntity<ErrorResponse> {
        val body = ErrorResponse.of(
            timestamp = LocalDateTime.now(clock),
            status = HttpStatus.METHOD_NOT_ALLOWED,
            code = "METHOD_NOT_ALLOWED",
            message = "Метод ${ex.method} не поддерживается для этого ресурса",
        )
        // 405 по RFC 7231 обязан содержать заголовок Allow со списком разрешённых методов.
        val builder = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        ex.supportedHttpMethods?.let { builder.allow(*it.toTypedArray()) }
        return builder.body(body)
    }

    /** Content-Type запроса не поддерживается (обычно не application/json). */
    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun handleUnsupportedMediaType(ex: HttpMediaTypeNotSupportedException): ResponseEntity<ErrorResponse> =
        errorResponse(
            status = HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            code = "UNSUPPORTED_MEDIA_TYPE",
            message = "Content-Type ${ex.contentType} не поддерживается",
        )

    /** Клиент в Accept просит формат, которого мы не умеем. */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException::class)
    fun handleNotAcceptable(ex: HttpMediaTypeNotAcceptableException): ResponseEntity<ErrorResponse> =
        errorResponse(
            status = HttpStatus.NOT_ACCEPTABLE,
            code = "NOT_ACCEPTABLE",
            message = "Ни один из Accept-типов не поддерживается сервером",
        )

    /**
     * Последний рубеж: любая необработанная ошибка — 500. Логируем со
     * стектрейсом, клиенту отдаём нейтральное сообщение без деталей —
     * стек и SQL-текст в ошибке наружу утекать не должны.
     */
    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ErrorResponse> {
        log.error("Необработанная ошибка при обслуживании запроса", ex)
        return errorResponse(
            status = HttpStatus.INTERNAL_SERVER_ERROR,
            code = "INTERNAL_ERROR",
            message = "Внутренняя ошибка сервера",
        )
    }

    /**
     * Собирает человекочитаемое описание сломанного поля. Для enum-полей
     * перечисляет допустимые значения — помогает фронтенду и API-юзерам
     * не гадать.
     */
    private fun buildFieldErrorDetail(cause: MismatchedInputException): String {
        if (cause is InvalidFormatException) {
            val target = cause.targetType
            if (target != null && target.isEnum) {
                val allowed = target.enumConstants.joinToString(", ") { it.toString() }
                return "недопустимое значение «${cause.value}»; допустимые: $allowed"
            }
        }
        return "неверный формат значения"
    }

    /**
     * Общий конструктор ответа. Вынесен, чтобы не дублировать в каждом
     * хендлере `ResponseEntity.status(...).body(ErrorResponse.of(...))`.
     */
    private fun errorResponse(
        status: HttpStatus,
        code: String,
        message: String?,
        errors: List<FieldError>? = null,
    ): ResponseEntity<ErrorResponse> = ResponseEntity
        .status(status)
        .body(ErrorResponse.of(LocalDateTime.now(clock), status, code, message, errors))
}
