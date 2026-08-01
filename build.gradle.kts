plugins {
    java
    id("org.springframework.boot") version "4.1.0"
}

group = "com.ranko"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

// Single source of truth for every Spring-managed dependency version.
// Using Gradle's native platform() support instead of the io.spring.dependency-management
// plugin: fewer moving parts, and it behaves identically.
val springBootVersion = "4.1.0"

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))
    testImplementation(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    implementation("org.flywaydb:flyway-core")
    // Required since Flyway 10: database support was split into per-vendor modules.
    // Without this you get "Unsupported Database: PostgreSQL" at startup.
    implementation("org.flywaydb:flyway-database-postgresql")

    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Spring Boot 4 split MockMvc test support out of spring-boot-starter-test into a
    // per-web-stack module; we're on Spring MVC, so pull that one in explicitly.
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    // Testcontainers 2.x renamed these modules from "junit-jupiter"/"postgresql" to the
    // "testcontainers-" prefixed artifacts; the Spring Boot BOM manages the new names.
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}
