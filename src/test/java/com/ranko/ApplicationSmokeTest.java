package com.ranko;

import com.ranko.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 0 acceptance: the whole pipeline stands up.
 * <p>
 * If these three pass, then Gradle resolved the dependency tree, Testcontainers started
 * Postgres, Flyway applied V1, Hibernate validated its mappings against the result
 * (ddl-auto=validate fails startup otherwise), and the web layer is serving.
 */
@IntegrationTest
class ApplicationSmokeTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("application context loads and reports healthy")
    void healthEndpointReportsUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                // Comes from the Postgres health indicator — proves a real connection,
                // not just that the bean graph assembled.
                .andExpect(jsonPath("$.components.db.status").value("UP"));
    }

    @Test
    @DisplayName("Flyway applied the V1 migration")
    void flywayMigrationApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success = true",
                Integer.class);

        assertThat(applied)
                .as("V1__initial_schema.sql should have been applied exactly once")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("V1 created the users table with the expected columns")
    void usersTableExists() {
        var columns = jdbcTemplate.queryForList(
                "select column_name from information_schema.columns "
                        + "where table_schema = 'public' and table_name = 'users'",
                String.class);

        assertThat(columns)
                .containsExactlyInAnyOrder("id", "email", "display_name", "role", "created_at");
    }
}
