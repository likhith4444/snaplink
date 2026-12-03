package com.likhith.snaplink.config;

import java.time.Clock;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Core beans with no dependencies of their own.
 * Kept separate from {@link WebConfig} so beans that need the Clock (like the
 * rate limiter) never depend on a configuration class that depends on them.
 */
@Configuration
public class AppConfig {

    /** Injected everywhere time matters, so tests can use a fixed clock. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public OpenAPI openApi() {
        return new OpenAPI().info(new Info()
                .title("SnapLink API")
                .version("1.0.0")
                .description("Create, resolve and track short links."));
    }
}
