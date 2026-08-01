package com.ranko.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real Postgres for tests, not H2.
 * <p>
 * H2 would be faster to start and would also quietly let bugs through: this project
 * leans on {@code SELECT ... FOR UPDATE SKIP LOCKED}, {@code jsonb}, and {@code timestamptz}
 * semantics that H2 either lacks or approximates. A test suite that passes on a database
 * you don't deploy is worth very little.
 * <p>
 * {@code @ServiceConnection} wires the container's JDBC URL, user and password into the
 * application context automatically — no {@code @DynamicPropertySource} needed. Because the
 * container is a bean, Spring's context caching starts it once and reuses it across every
 * test class sharing this configuration.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>("postgres:17-alpine");
    }
}
