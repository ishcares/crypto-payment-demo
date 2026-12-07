package com.ishita.payment;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for tests that need the whole application and a real PostgreSQL.
 *
 * Testcontainers starts a throwaway Postgres in Docker (same version as docker-compose.yml).
 * @ServiceConnection tells Spring Boot to point the datasource at it automatically, so
 * no URL/username/password is configured anywhere for tests.
 *
 * "Singleton container" pattern: ONE database is started for the whole test run (static block)
 * and shared by every test class. Why not one per class? Spring caches and reuses the started
 * application between test classes; if each class stopped its own database, the reused
 * application would still point at a database that no longer exists.
 * Testcontainers removes the container automatically when the test run ends.
 *
 * disabledWithoutDocker = true: if Docker isn't running, these tests are SKIPPED (not failed),
 * so the fast unit tests can still run anywhere.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static {
        POSTGRES.start();
    }
}
