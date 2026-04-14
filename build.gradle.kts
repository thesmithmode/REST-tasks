plugins {
    kotlin("jvm") version "1.9.25"
    kotlin("plugin.spring") version "1.9.25"
    id("org.springframework.boot") version "3.3.5"
    id("io.spring.dependency-management") version "1.1.6"
}

group = "com.example"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Web MVC: контроллеры поддерживают возврат Mono/Flux через async servlet.
    implementation("org.springframework.boot:spring-boot-starter-web")
    // JdbcClient + DataSource автоконфигурация.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    // Bean Validation (jakarta.validation) для DTO.
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // Reactor используется напрямую в сервисном слое.
    implementation("io.projectreactor:reactor-core")
    // Flyway выполняет миграции при старте.
    implementation("org.flywaydb:flyway-core")
    // Actuator: /actuator/health для liveness/readiness-проб в k8s/docker.
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // Kotlin-рантайм для JSON и рефлексии.
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")

    // БД: H2 как основная для dev/test, драйвер PostgreSQL — для профиля postgres.
    runtimeOnly("com.h2database:h2")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test") {
        // Исключаем mockito — в Kotlin используем MockK.
        exclude(group = "org.mockito")
    }
    testImplementation("io.projectreactor:reactor-test")
    testImplementation("io.mockk:mockk:1.13.12")
    testImplementation("com.ninja-squad:springmockk:4.0.2")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
