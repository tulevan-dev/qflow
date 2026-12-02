package com.qflow.hello;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class HelloDatabaseTimezoneTests {

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16")
                    .withDatabaseName("hello_db")
                    .withUsername("hello_app");

    @Autowired private JdbcTemplate jdbc;

    @Test
    void usesUtcForPostgresSessionAndAppliesFlywayBaseline() {
        assertThat(jdbc.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT success FROM flyway_schema_history WHERE version = '1'",
                                Boolean.class))
                .isTrue();
    }
}
