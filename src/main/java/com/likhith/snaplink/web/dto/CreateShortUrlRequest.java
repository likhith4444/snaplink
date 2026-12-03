package com.likhith.snaplink.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateShortUrlRequest(
        @Schema(example = "https://github.com/likhith4444")
        @NotBlank @Size(max = 2048) String url,

        @Schema(description = "Optional custom code (3-32 chars: letters, digits, - or _)", example = "my-github")
        String customAlias,

        @Schema(description = "Optional expiry in days (1-365)", example = "30")
        @Positive @Max(365) Integer expiresInDays) {
}
