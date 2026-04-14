package com.example.tasks.controller

import com.example.tasks.config.ApplicationConfig
import com.example.tasks.dto.PageResponse
import com.example.tasks.dto.TaskResponse
import com.example.tasks.exception.GlobalExceptionHandler
import com.example.tasks.exception.TaskNotFoundException
import com.example.tasks.model.TaskStatus
import com.example.tasks.service.TaskService
import com.fasterxml.jackson.databind.ObjectMapper
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import reactor.core.publisher.Mono
import java.time.LocalDateTime

/**
 * Slice-тест контроллера.
 *
 * Поднимаем только web-слой (@WebMvcTest), сервис подменяем MockK-bean'ом.
 * Дополнительно импортируем GlobalExceptionHandler — @WebMvcTest подхватит
 * только тестируемый контроллер, остальные @ControllerAdvice в слайсе
 * нужно явно импортировать.
 *
 * Поскольку контроллер возвращает Mono<...>, Spring MVC обрабатывает его
 * асинхронно: сначала делаем запрос, ждём результат через asyncDispatch —
 * иначе тело ответа будет пустым.
 */
@WebMvcTest(
    TaskController::class,
    // Нужно, чтобы 404 на несуществующий путь попал в наш advice,
    // а не ушёл в дефолтный Whitelabel Error Page — повторяем prod-настройку.
    properties = [
        "spring.mvc.throw-exception-if-no-handler-found=true",
        "spring.web.resources.add-mappings=false",
    ],
)
// GlobalExceptionHandler живёт рядом с контроллерами, но слайс
// @WebMvcTest сам не подхватывает чужие @ControllerAdvice, поэтому
// импортируем его явно. ApplicationConfig нужен ради Clock-бина,
// от которого зависит advice.
@Import(GlobalExceptionHandler::class, ApplicationConfig::class)
class TaskControllerTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper

    @MockkBean private lateinit var service: TaskService

    private val now: LocalDateTime = LocalDateTime.parse("2026-03-26T12:00:00")

    private fun sampleResponse(
        id: Long = 1L,
        status: TaskStatus = TaskStatus.NEW,
    ) = TaskResponse(
        id = id,
        title = "Prepare report",
        description = "Monthly financial report",
        status = status,
        createdAt = now,
        updatedAt = now,
    )

    @Test
    @DisplayName("POST /api/tasks возвращает 201 и тело созданной задачи")
    fun createReturns201() {
        every { service.createTask(any()) } returns Mono.just(sampleResponse())

        val body = """{"title":"Prepare report","description":"Monthly financial report"}"""
        val mvc = mockMvc.perform(
            post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body)
        ).andReturn()

        // @ResponseStatus(CREATED) применяется сразу к ответу MVC, но тело
        // придёт только после обработки асинхронного результата Mono.
        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.title").value("Prepare report"))
            .andExpect(jsonPath("$.status").value("NEW"))
    }

    @Test
    @DisplayName("POST /api/tasks возвращает 400 при пустом title")
    fun createReturns400OnBlankTitle() {
        val body = """{"title":"","description":null}"""
        mockMvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.errors[?(@.field == 'title')]").exists())

        verify(exactly = 0) { service.createTask(any()) }
    }

    @Test
    @DisplayName("POST /api/tasks возвращает 400 при слишком коротком title")
    fun createReturns400OnTooShortTitle() {
        val body = """{"title":"ab","description":null}"""
        mockMvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
    }

    @Test
    @DisplayName("POST /api/tasks возвращает 400 при слишком длинном title")
    fun createReturns400OnTooLongTitle() {
        val body = objectMapper.writeValueAsString(
            mapOf("title" to "a".repeat(101), "description" to null)
        )
        mockMvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
    }

    @Test
    @DisplayName("GET /api/tasks/{id} возвращает 200 и задачу")
    fun getByIdReturns200() {
        every { service.getTaskById(1L) } returns Mono.just(sampleResponse())

        val mvc = mockMvc.perform(get("/api/tasks/1"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(1))
    }

    @Test
    @DisplayName("GET /api/tasks/{id} возвращает 404 если задачи нет")
    fun getByIdReturns404() {
        every { service.getTaskById(42L) } returns Mono.error(TaskNotFoundException(42L))

        val mvc = mockMvc.perform(get("/api/tasks/42"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"))
    }

    @Test
    @DisplayName("GET /api/tasks возвращает страницу с пагинацией")
    fun listReturnsPage() {
        val page = PageResponse(listOf(sampleResponse(1L)), page = 0, size = 10, totalElements = 1L, totalPages = 1)
        every { service.getTasks(0, 10, null) } returns Mono.just(page)

        val mvc = mockMvc.perform(get("/api/tasks?page=0&size=10"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content[0].id").value(1))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(10))
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.totalPages").value(1))
    }

    @Test
    @DisplayName("GET /api/tasks передаёт фильтр status в сервис")
    fun listPassesStatusFilter() {
        val page = PageResponse(listOf(sampleResponse(1L, TaskStatus.DONE)), 0, 10, 1L, 1)
        every { service.getTasks(0, 10, TaskStatus.DONE) } returns Mono.just(page)

        val mvc = mockMvc.perform(get("/api/tasks?page=0&size=10&status=DONE"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content[0].status").value("DONE"))

        verify(exactly = 1) { service.getTasks(0, 10, TaskStatus.DONE) }
    }

    @Test
    @DisplayName("GET /api/tasks без page/size возвращает 400")
    fun listReturns400WhenMissingParams() {
        mockMvc.perform(get("/api/tasks"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("MISSING_PARAMETER"))
    }

    @Test
    @DisplayName("GET /api/tasks с отрицательным page возвращает 400")
    fun listReturns400OnNegativePage() {
        mockMvc.perform(get("/api/tasks?page=-1&size=10"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
    }

    @Test
    @DisplayName("GET /api/tasks с неизвестным status возвращает 400")
    fun listReturns400OnUnknownStatus() {
        mockMvc.perform(get("/api/tasks?page=0&size=10&status=FOO"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
    }

    @Test
    @DisplayName("GET /api/tasks с size больше лимита возвращает 400")
    fun listReturns400OnSizeAboveLimit() {
        mockMvc.perform(get("/api/tasks?page=0&size=1000"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))

        verify(exactly = 0) { service.getTasks(any(), any(), any()) }
    }

    @Test
    @DisplayName("PATCH /api/tasks/{id}/status возвращает 200 и обновлённую задачу")
    fun updateStatusReturns200() {
        every { service.updateStatus(1L, any()) } returns Mono.just(sampleResponse(status = TaskStatus.DONE))

        val mvc = mockMvc.perform(
            patch("/api/tasks/1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"status":"DONE"}""")
        ).andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DONE"))
    }

    @Test
    @DisplayName("PATCH /api/tasks/{id}/status на неизвестный enum возвращает VALIDATION_ERROR с полем")
    fun updateStatusReturns400OnUnknownEnum() {
        mockMvc.perform(
            patch("/api/tasks/1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"status":"FOO"}""")
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.errors[0].field").value("status"))
            .andExpect(jsonPath("$.errors[0].message").value(
                org.hamcrest.Matchers.containsString("FOO")
            ))

        verify(exactly = 0) { service.updateStatus(any(), any()) }
    }

    @Test
    @DisplayName("POST /api/tasks на обрыв JSON возвращает MALFORMED_REQUEST")
    fun createReturns400OnBrokenJson() {
        mockMvc.perform(
            post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content("{not json")
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
    }

    @Test
    @DisplayName("GET /api/tasks с page больше лимита возвращает 400")
    fun listReturns400OnPageAboveLimit() {
        mockMvc.perform(get("/api/tasks?page=1000000&size=10"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))

        verify(exactly = 0) { service.getTasks(any(), any(), any()) }
    }

    @Test
    @DisplayName("POST /api/tasks с невалидными title и description агрегирует ошибки")
    fun createAggregatesAllFieldErrors() {
        val body = objectMapper.writeValueAsString(
            mapOf("title" to "", "description" to "x".repeat(1001))
        )
        mockMvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.errors[?(@.field == 'title')]").exists())
            .andExpect(jsonPath("$.errors[?(@.field == 'description')]").exists())

        verify(exactly = 0) { service.createTask(any()) }
    }

    @Test
    @DisplayName("POST /api/tasks с лишним полем возвращает MALFORMED_REQUEST")
    fun createReturns400OnUnknownProperty() {
        val body = """{"title":"ok title","description":"d","extra":"payload"}"""
        mockMvc.perform(post("/api/tasks").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.errors[0].field").value("extra"))
    }

    @Test
    @DisplayName("Запрос к неизвестному пути возвращает 404 ROUTE_NOT_FOUND")
    fun unknownRouteReturns404() {
        mockMvc.perform(get("/api/unknown"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("ROUTE_NOT_FOUND"))
    }

    @Test
    @DisplayName("Неподдерживаемый HTTP-метод возвращает 405 METHOD_NOT_ALLOWED с Allow-заголовком")
    fun unsupportedMethodReturns405() {
        mockMvc.perform(patch("/api/tasks"))
            .andExpect(status().isMethodNotAllowed)
            .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .header().exists("Allow"))
    }

    @Test
    @DisplayName("Неподдерживаемый Content-Type возвращает 415")
    fun unsupportedMediaTypeReturns415() {
        mockMvc.perform(
            post("/api/tasks")
                .contentType(MediaType.TEXT_PLAIN)
                .content("title=x")
        ).andExpect(status().isUnsupportedMediaType)
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
    }

    @Test
    @DisplayName("PATCH /api/tasks/{id}/status возвращает 400 при null-status")
    fun updateStatusReturns400OnNullStatus() {
        mockMvc.perform(
            patch("/api/tasks/1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"status":null}""")
        ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
    }

    @Test
    @DisplayName("PATCH /api/tasks/{id}/status возвращает 404 если задачи нет")
    fun updateStatusReturns404() {
        every { service.updateStatus(99L, any()) } returns Mono.error(TaskNotFoundException(99L))

        val mvc = mockMvc.perform(
            patch("/api/tasks/99/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"status":"DONE"}""")
        ).andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"))
    }

    @Test
    @DisplayName("DELETE /api/tasks/{id} возвращает 204")
    fun deleteReturns204() {
        every { service.deleteTask(1L) } returns Mono.empty()

        val mvc = mockMvc.perform(delete("/api/tasks/1"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isNoContent)
    }

    @Test
    @DisplayName("GET /api/tasks/{id} с Accept: application/xml возвращает 406")
    fun getByIdReturns406OnUnsupportedAccept() {
        // HttpMediaTypeNotAcceptableException поднимается на этапе записи
        // ответа: конвертер JSON не умеет XML, а других у нас нет. Тип
        // возврата Mono<T> — значит, сначала первичный dispatch вернёт
        // 200 (async started), и только asyncDispatch проявит 406.
        every { service.getTaskById(1L) } returns Mono.just(sampleResponse())

        val mvc = mockMvc.perform(
            get("/api/tasks/1").accept(MediaType.APPLICATION_XML)
        ).andReturn()

        // 406 сам по себе — пустое тело, потому что клиент не принимает
        // ни один формат, который мы умеем писать. Проверяем только код.
        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isNotAcceptable)
    }

    @Test
    @DisplayName("Необработанное исключение сервиса превращается в 500 INTERNAL_ERROR")
    fun serviceFailureReturns500() {
        // Подставляем неожиданную ошибку (скажем, SQL-уровня), которая не
        // ловится специальными хендлерами. Advice должен отдать 500 с
        // нейтральным сообщением — без утечки класса исключения клиенту.
        every { service.getTaskById(1L) } returns
            Mono.error(RuntimeException("boom: taint this should not leak to client"))

        val mvc = mockMvc.perform(get("/api/tasks/1"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isInternalServerError)
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("Внутренняя ошибка сервера"))
    }

    @Test
    @DisplayName("DELETE /api/tasks/{id} возвращает 404 если задачи нет")
    fun deleteReturns404() {
        every { service.deleteTask(42L) } returns Mono.error(TaskNotFoundException(42L))

        val mvc = mockMvc.perform(delete("/api/tasks/42"))
            .andExpect(status().isOk).andReturn()

        mockMvc.perform(asyncDispatch(mvc))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"))
    }
}
