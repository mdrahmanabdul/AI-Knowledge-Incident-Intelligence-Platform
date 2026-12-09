package com.akiip.incidentintelligenceservice;

import org.flywaydb.core.Flyway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Real PostgreSQL 17 + pgvector in Docker for incident tests (Docker Desktop must be running).
 *
 * <p>incident-intelligence-service owns no migrations: the schema comes from ingestion-service. So after starting the
 * container we apply ingestion-service's migration files (and its dev seed) with the Flyway library,
 * straight from that module's source folder. Same SQL as production, no copy to keep in sync.
 * {@code @ServiceConnection} points Spring's DataSource at the container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestContainerConfig {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        PostgreSQLContainer container = new PostgreSQLContainer(
                DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));
        container.start();
        Path resources = ingestionResources();
        Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations("filesystem:" + resources.resolve("db/migration"), "filesystem:" + resources.resolve("db/dev"))
                .load()
                .migrate();
        return container;
    }

    /** Works whether tests run from the query-service folder (Maven, Eclipse) or the repository root. */
    private static Path ingestionResources() {
        for (String candidate : new String[]{"../ingestion-service", "ingestion-service"}) {
            Path resources = Path.of(candidate, "src", "main", "resources").toAbsolutePath().normalize();
            if (Files.isDirectory(resources.resolve("db/migration"))) {
                return resources;
            }
        }
        throw new IllegalStateException("Cannot find ingestion-service/src/main/resources/db/migration from "
                + Path.of("").toAbsolutePath() + ". Run the tests from the akiip or query-service folder.");
    }
}
