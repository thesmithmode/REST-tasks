plugins {
    kotlin("jvm") version "1.9.25"
    kotlin("plugin.spring") version "1.9.25"
    id("org.springframework.boot") version "3.3.5"
    id("io.spring.dependency-management") version "1.1.6"
    // Покрытие тестами: отчёты jacocoTestReport + ворота jacocoTestCoverageVerification.
    jacoco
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
    // После каждого run'а test'ов — обновлённые данные для JaCoCo.
    finalizedBy(tasks.jacocoTestReport)
}

jacoco {
    // Минимальная версия JaCoCo, совместимая с JDK 21 + современным байткодом.
    toolVersion = "0.8.12"
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)   // для CI (codecov/sonar).
        html.required.set(true)  // удобно открыть локально.
    }
    // Из отчёта убираем тривиальные классы, где покрытие бессмысленно
    // или искажает реальную картину: DTO/модельки (обычные data-классы)
    // и точку входа TasksApplication.
    classDirectories.setFrom(
        files(classDirectories.files.map { root ->
            fileTree(root) {
                exclude(
                    "com/example/tasks/TasksApplicationKt.class",
                    "com/example/tasks/TasksApplication.class",
                    "com/example/tasks/dto/**",
                    "com/example/tasks/model/**",
                    "com/example/tasks/config/**",
                )
            }
        }),
    )
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.jacocoTestReport)
    classDirectories.setFrom(tasks.jacocoTestReport.get().classDirectories)
    violationRules {
        rule {
            // Порог 80% по инструкциям — не перфекционизм, но не даёт
            // незаметно просадить покрытие при будущих правках.
            limit {
                counter = "INSTRUCTION"
                minimum = "0.80".toBigDecimal()
            }
            // Отдельно — ветвление: гарантирует, что хотя бы половина
            // if-else-путей протоптана тестами.
            limit {
                counter = "BRANCH"
                minimum = "0.70".toBigDecimal()
            }
        }
    }
}

// check = тесты + отчёт + проверка порогов. CI всегда гоняет `./gradlew check`.
tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}
