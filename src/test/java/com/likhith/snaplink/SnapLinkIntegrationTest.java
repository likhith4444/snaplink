package com.likhith.snaplink;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end test against real PostgreSQL and Redis containers (requires Docker).
 * Exercises Flyway migrations, JPA, the Redis cache and the Redis rate limiter together.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@TestPropertySource(properties = "snaplink.rate-limit.requests-per-minute=5")
class SnapLinkIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired
    private MockMvc mvc;

    @Test
    void fullLifecycle_create_redirect_countClicks_delete() throws Exception {
        String body = "{\"url\":\"https://github.com/likhith4444\",\"customAlias\":\"gh-profile\"}";
        mvc.perform(post("/api/urls").header("X-Forwarded-For", "10.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("gh-profile"));

        // first redirect: cache miss -> DB; second: served from Redis
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/gh-profile"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "https://github.com/likhith4444"));
        }

        mvc.perform(get("/api/urls/gh-profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clickCount").value(2));

        // same alias again -> conflict
        mvc.perform(post("/api/urls").header("X-Forwarded-For", "10.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        mvc.perform(delete("/api/urls/gh-profile").header("X-Forwarded-For", "10.0.0.1"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/gh-profile")).andExpect(status().isNotFound());
    }

    @Test
    void rateLimitIsEnforcedPerClient() throws Exception {
        String body = "{\"url\":\"https://example.com\"}";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/urls").header("X-Forwarded-For", "10.9.9.9")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated());
        }
        mvc.perform(post("/api/urls").header("X-Forwarded-For", "10.9.9.9")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        // a different client is unaffected
        mvc.perform(post("/api/urls").header("X-Forwarded-For", "10.8.8.8")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    void healthProbesAreUp() throws Exception {
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
    }
}
