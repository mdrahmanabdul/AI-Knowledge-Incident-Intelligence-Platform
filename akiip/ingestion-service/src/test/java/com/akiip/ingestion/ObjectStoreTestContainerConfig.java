package com.akiip.ingestion;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

/**
 * Starts RustFS (S3-compatible, same image as docker-compose.yml) for tests and points
 * {@code akiip.storage.*} at it. Docker Desktop must be running.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ObjectStoreTestContainerConfig {

    static final int S3_PORT = 9000;
    static final String ACCESS_KEY = "test-access";
    static final String SECRET_KEY = "test-secret-key";

    @Bean
    GenericContainer<?> objectStore() {
        return new GenericContainer<>(DockerImageName.parse("rustfs/rustfs:latest"))
                .withEnv("RUSTFS_ACCESS_KEY", ACCESS_KEY)
                .withEnv("RUSTFS_SECRET_KEY", SECRET_KEY)
                .withEnv("RUSTFS_VOLUMES", "/data")
                .withEnv("RUSTFS_ADDRESS", "0.0.0.0:" + S3_PORT)
                .withTmpFs(Map.of("/data", "rw"))
                .withExposedPorts(S3_PORT)
                // Any HTTP answer (even 403 for an anonymous request) means the S3 API is up.
                .waitingFor(Wait.forHttp("/").forPort(S3_PORT).forStatusCodeMatching(code -> code > 0));
    }

    @Bean
    DynamicPropertyRegistrar objectStoreProperties(GenericContainer<?> objectStore) {
        return registry -> {
            registry.add("akiip.storage.endpoint",
                    () -> "http://" + objectStore.getHost() + ":" + objectStore.getMappedPort(S3_PORT));
            registry.add("akiip.storage.access-key", () -> ACCESS_KEY);
            registry.add("akiip.storage.secret-key", () -> SECRET_KEY);
            registry.add("akiip.storage.bucket", () -> "akiip-raw-test");
        };
    }
}
