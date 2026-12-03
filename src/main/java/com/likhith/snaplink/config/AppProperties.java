package com.likhith.snaplink.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed application settings bound from the {@code snaplink.*} properties.
 */
@Validated
@ConfigurationProperties(prefix = "snaplink")
public record AppProperties(
        @NotBlank String baseUrl,
        @Min(4) @Max(16) int codeLength,
        @NotNull @Valid RateLimit rateLimit) {

    public record RateLimit(@Min(1) int requestsPerMinute) {
    }
}
