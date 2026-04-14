package com.example.tasks.dto

/**
 * Универсальный контейнер для страницы результатов.
 *
 * Собственная обёртка, а не `org.springframework.data.domain.Page`, по двум
 * причинам: (1) ТЗ задаёт точный JSON-формат `{content, page, size,
 * totalElements, totalPages}`, (2) в проекте нет Spring Data, тянуть её
 * ради одного типа — лишнее.
 */
data class PageResponse<T>(
    val content: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
) {
    companion object {
        fun <T> of(content: List<T>, page: Int, size: Int, totalElements: Long): PageResponse<T> {
            // При size=0 деление невозможно — защита от некорректного ввода.
            val totalPages = if (size <= 0) 0 else ((totalElements + size - 1) / size).toInt()
            return PageResponse(content, page, size, totalElements, totalPages)
        }
    }
}
