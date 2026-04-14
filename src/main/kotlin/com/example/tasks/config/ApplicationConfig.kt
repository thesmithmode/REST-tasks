package com.example.tasks.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import reactor.core.scheduler.Scheduler
import reactor.core.scheduler.Schedulers
import java.time.Clock

/**
 * Инфраструктурные бины, инжектируемые в доменные слои.
 *
 * [Clock] и [Scheduler] вынесены сюда, а не оставлены дефолтами в
 * конструкторах сервиса/advice, потому что это явное решение: тестам
 * достаточно подменить бины в контексте, продакшену — поменять
 * конфигурацию, не правя исходники. Для интеграционных тестов, где
 * контекст поднимается целиком, это единственный способ получить
 * детерминированное время в ответах с ошибками.
 */
@Configuration
class ApplicationConfig {

    /** Системные часы в зоне JVM. Тесты подменяют Clock.fixed(...). */
    @Bean
    fun clock(): Clock = Clock.systemDefaultZone()

    /**
     * Пул для блокирующего IO в реактивном конвейере сервиса.
     * boundedElastic — штатный рецепт «реактивный код + JDBC», его
     * дефолтный размер (10 * CPU) переживает пиковые RPS без OOM.
     */
    @Bean
    fun jdbcScheduler(): Scheduler = Schedulers.boundedElastic()
}
