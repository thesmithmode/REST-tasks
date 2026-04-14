# REST-сервис «Каталог задач»

Backend-сервис для управления задачами. Тестовое задание: REST API
на **Kotlin + Spring Boot 3.3**, слоистая архитектура
`Controller → Service → Repository`, **Project Reactor** (`Mono`)
в сервисном слое, доступ к данным — **JdbcClient** с native SQL,
миграции через **Flyway**.

## Стек

- Kotlin 1.9, JDK 21, Gradle Kotlin DSL (Gradle 8.14 через wrapper).
- Spring Boot 3.3, Spring Web MVC с async-поддержкой `Mono`/`Flux`.
- Spring JDBC (`JdbcClient`) + native SQL, без ORM.
- H2 in-memory (по умолчанию) либо PostgreSQL (профиль `postgres`).
- JUnit 5, MockK + SpringMockK, Reactor Test (`StepVerifier`),
  `@WebMvcTest`, `@JdbcTest`.

## Архитектура

```
src/main/kotlin/com/example/tasks/
├── TasksApplication.kt
├── controller/TaskController.kt        # HTTP-слой, @Valid и @Validated
├── service/TaskService.kt              # Mono-конвейеры поверх boundedElastic
├── repository/TaskRepository.kt        # native SQL через JdbcClient
├── model/{Task, TaskStatus}.kt         # доменная модель
├── dto/                                # DTO запросов/ответов + PageResponse
└── exception/                          # TaskNotFoundException + @RestControllerAdvice

src/main/resources/
├── application.yml                     # H2 по умолчанию, профиль postgres
└── db/migration/V1__create_tasks.sql   # Flyway-миграция
```

Ключевые решения описаны в сообщениях коммитов — смотрите `git log`.

## Запуск

### На H2 (по умолчанию, ничего ставить не нужно)

```bash
./gradlew bootRun
```

Приложение поднимется на `http://localhost:8080`, Flyway создаст
таблицу `tasks` в in-memory H2.

### На PostgreSQL

```bash
SPRING_PROFILES_ACTIVE=postgres \
DB_URL=jdbc:postgresql://localhost:5432/tasks \
DB_USERNAME=tasks \
DB_PASSWORD=tasks \
./gradlew bootRun
```

## Тесты

Все тесты:

```bash
./gradlew test
```

Отдельные слои:

```bash
./gradlew test --tests "com.example.tasks.service.TaskServiceTest"
./gradlew test --tests "com.example.tasks.controller.TaskControllerTest"
./gradlew test --tests "com.example.tasks.repository.TaskRepositoryTest"
```

Покрытие:

- `TaskServiceTest` — 9 кейсов: создание, чтение, обновление статуса
  (успех/404), удаление (успех/404), пагинация с фильтром и без.
- `TaskControllerTest` — 17 кейсов: HTTP-статусы (201, 200, 204, 404,
  400), валидация тел и параметров, обработка неизвестного enum.
- `TaskRepositoryTest` — 8 кейсов на реальной H2 с Flyway: SQL,
  маппинг, `LIMIT/OFFSET`, `CURRENT_TIMESTAMP` в UPDATE.

## API

### Создать задачу

```bash
curl -X POST http://localhost:8080/api/tasks \
  -H 'Content-Type: application/json' \
  -d '{"title": "Prepare report", "description": "Monthly financial report"}'
```

Ответ `201 Created`:

```json
{
  "id": 1,
  "title": "Prepare report",
  "description": "Monthly financial report",
  "status": "NEW",
  "createdAt": "2026-03-26T12:00:00",
  "updatedAt": "2026-03-26T12:00:00"
}
```

### Список задач с пагинацией и фильтром

```bash
curl 'http://localhost:8080/api/tasks?page=0&size=10'
curl 'http://localhost:8080/api/tasks?page=0&size=10&status=NEW'
```

Ответ `200 OK`:

```json
{
  "content": [ ... ],
  "page": 0,
  "size": 10,
  "totalElements": 1,
  "totalPages": 1
}
```

Параметры `page` и `size` обязательны. Сортировка — `createdAt DESC`.

### Получить задачу по id

```bash
curl http://localhost:8080/api/tasks/1
```

`200 OK` с задачей либо `404 Not Found` с телом
`{"code":"TASK_NOT_FOUND", ...}`.

### Обновить статус

```bash
curl -X PATCH http://localhost:8080/api/tasks/1/status \
  -H 'Content-Type: application/json' \
  -d '{"status": "DONE"}'
```

`200 OK`, `updatedAt` в ответе обновлён (через `CURRENT_TIMESTAMP`
на стороне БД).

### Удалить задачу

```bash
curl -X DELETE http://localhost:8080/api/tasks/1 -i
```

`204 No Content`, без тела.

## Формат ошибок

Все ошибки возвращаются единым форматом:

```json
{
  "timestamp": "2026-03-26T12:00:00",
  "status": 400,
  "code": "VALIDATION_ERROR",
  "message": "Ошибка валидации запроса",
  "errors": [
    { "field": "title", "message": "длина title должна быть от 3 до 100 символов" }
  ]
}
```

Коды:

| Код                | Когда возникает                                      |
|--------------------|------------------------------------------------------|
| `TASK_NOT_FOUND`   | задачи с таким id нет (404)                          |
| `VALIDATION_ERROR` | нарушена валидация тела или параметров (400)         |
| `MISSING_PARAMETER`| отсутствует обязательный `page`/`size` (400)         |
| `MALFORMED_REQUEST`| невалидный JSON, неизвестный enum в теле (400)       |
| `INVALID_PARAMETER`| неверный тип параметра в URL (например, `status=FOO`) (400) |
| `INTERNAL_ERROR`   | любое необработанное исключение (500)                |
