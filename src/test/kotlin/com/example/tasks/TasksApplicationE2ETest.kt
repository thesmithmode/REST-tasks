package com.example.tasks

import com.example.tasks.dto.TaskResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import com.example.tasks.model.TaskStatus

/**
 * Smoke-тест приложения целиком: поднимает Spring Boot на случайном
 * порту с H2 и Flyway, дёргает API через HTTP, проверяет сквозной
 * сценарий create → get → list → patch → delete → 404.
 *
 * В отличие от слайс-тестов (@WebMvcTest, @JdbcTest), здесь проверяется
 * связка всех слоёв: маршрутизация, сериализация JSON, валидация,
 * Reactor-async в MVC, транзакционность репозитория, реальные миграции.
 *
 * Запускается медленнее остальных тестов (старт контекста), поэтому
 * покрывает только главный happy path + один кейс 404.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TasksApplicationE2ETest @Autowired constructor(
    private val rest: TestRestTemplate,
) {

    @BeforeEach
    fun setUpRequestFactory() {
        // Дефолтный SimpleClientHttpRequestFactory не поддерживает PATCH —
        // java.net.HttpURLConnection его просто не знает. Переключаемся
        // на JdkClientHttpRequestFactory поверх java.net.http.HttpClient:
        // он умеет все современные методы и не тянет внешних зависимостей.
        rest.restTemplate.requestFactory = JdkClientHttpRequestFactory()
    }

    /** Заголовки `Content-Type: application/json` для тел запросов. */
    private fun jsonHeaders() = HttpHeaders().apply { contentType = MediaType.APPLICATION_JSON }

    @Test
    @DisplayName("Полный сценарий CRUD через HTTP")
    fun fullCrudFlow() {
        // --- CREATE ---
        val createBody = """{"title":"E2E task","description":"integration test"}"""
        val created = rest.postForEntity(
            "/api/tasks",
            HttpEntity(createBody, jsonHeaders()),
            TaskResponse::class.java,
        )
        assertEquals(HttpStatus.CREATED, created.statusCode)
        val createdBody = created.body
        assertNotNull(createdBody)
        val id = createdBody!!.id
        assertEquals("E2E task", createdBody.title)
        assertEquals(TaskStatus.NEW, createdBody.status)

        // --- GET by id ---
        val fetched = rest.getForEntity("/api/tasks/$id", TaskResponse::class.java)
        assertEquals(HttpStatus.OK, fetched.statusCode)
        assertEquals(id, fetched.body!!.id)

        // --- LIST с пагинацией ---
        val list = rest.getForEntity(
            "/api/tasks?page=0&size=10",
            Map::class.java,
        )
        assertEquals(HttpStatus.OK, list.statusCode)
        val content = list.body!!["content"] as List<*>
        assertTrue(content.isNotEmpty(), "Список задач не должен быть пустым после POST")

        // --- PATCH status ---
        val patched = rest.exchange(
            "/api/tasks/$id/status",
            HttpMethod.PATCH,
            HttpEntity("""{"status":"DONE"}""", jsonHeaders()),
            TaskResponse::class.java,
        )
        assertEquals(HttpStatus.OK, patched.statusCode)
        assertEquals(TaskStatus.DONE, patched.body!!.status)
        // updated_at в БД выставляется через CURRENT_TIMESTAMP, поэтому
        // не должен быть раньше createdAt — достаточная проверка.
        assertTrue(!patched.body!!.updatedAt.isBefore(patched.body!!.createdAt))

        // --- DELETE ---
        val deleted = rest.exchange("/api/tasks/$id", HttpMethod.DELETE, null, Void::class.java)
        assertEquals(HttpStatus.NO_CONTENT, deleted.statusCode)

        // --- GET после DELETE → 404 с ошибочным телом ---
        val afterDelete = rest.getForEntity("/api/tasks/$id", Map::class.java)
        assertEquals(HttpStatus.NOT_FOUND, afterDelete.statusCode)
        assertEquals("TASK_NOT_FOUND", afterDelete.body!!["code"])
    }

    @Test
    @DisplayName("POST с пустым title возвращает 400 и структуру VALIDATION_ERROR")
    fun validationErrorShape() {
        val response = rest.postForEntity(
            "/api/tasks",
            HttpEntity("""{"title":"","description":null}""", jsonHeaders()),
            Map::class.java,
        )
        assertEquals(HttpStatus.BAD_REQUEST, response.statusCode)
        assertEquals("VALIDATION_ERROR", response.body!!["code"])
        // errors — массив с полем "field": "title"
        val errors = response.body!!["errors"] as List<*>
        assertTrue(errors.any { (it as Map<*, *>)["field"] == "title" })
    }

    @Test
    @DisplayName("Неизвестный путь возвращает 404 ROUTE_NOT_FOUND через реальную связку")
    fun unknownRouteReturns404() {
        val response = rest.getForEntity("/api/does-not-exist", Map::class.java)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        assertEquals("ROUTE_NOT_FOUND", response.body!!["code"])
    }

    @Test
    @DisplayName("Неподдерживаемый HTTP-метод возвращает 405 с Allow-заголовком")
    fun unsupportedMethodReturns405() {
        // PATCH на коллекцию /api/tasks не объявлен — контроллер умеет POST/GET.
        val response = rest.exchange(
            "/api/tasks",
            HttpMethod.PATCH,
            HttpEntity("{}", jsonHeaders()),
            Map::class.java,
        )
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.statusCode)
        assertEquals("METHOD_NOT_ALLOWED", response.body!!["code"])
        assertNotNull(response.headers["Allow"], "заголовок Allow обязателен по RFC 7231")
    }

    @Test
    @DisplayName("Неподдерживаемый Content-Type возвращает 415")
    fun unsupportedMediaTypeReturns415() {
        val headers = HttpHeaders().apply { contentType = MediaType.TEXT_PLAIN }
        val response = rest.postForEntity(
            "/api/tasks",
            HttpEntity("title=x", headers),
            Map::class.java,
        )
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, response.statusCode)
        assertEquals("UNSUPPORTED_MEDIA_TYPE", response.body!!["code"])
    }

    @Test
    @DisplayName("/actuator/health доступен и возвращает статус UP")
    fun actuatorHealthIsUp() {
        val response = rest.getForEntity("/actuator/health", Map::class.java)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals("UP", response.body!!["status"])
    }
}
