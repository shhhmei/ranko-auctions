package com.ranko.support;

import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Full-stack test against a real Postgres: Flyway migrations run, Hibernate validates
 * its mappings against them, MockMvc is available for HTTP-level assertions.
 * <p>
 * Deliberately NOT {@code @Transactional} — a rolled-back test transaction would hide
 * exactly the concurrency and commit-boundary behaviour this project cares most about
 * (outbox writes, {@code SKIP LOCKED} claims). Tests clean up after themselves instead.
 *
 * @see Transactional
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@AutoConfigureMockMvc
@Import(com.ranko.support.TestcontainersConfiguration.class)
public @interface IntegrationTest {
}
