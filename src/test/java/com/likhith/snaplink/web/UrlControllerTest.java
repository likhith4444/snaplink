package com.likhith.snaplink.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.likhith.snaplink.ratelimit.RateLimiter;
import com.likhith.snaplink.service.Exceptions.AliasAlreadyExistsException;
import com.likhith.snaplink.service.Exceptions.ShortUrlExpiredException;
import com.likhith.snaplink.service.Exceptions.ShortUrlNotFoundException;
import com.likhith.snaplink.service.UrlService;
import com.likhith.snaplink.web.dto.CreateShortUrlRequest;
import com.likhith.snaplink.web.dto.ShortUrlResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {UrlController.class, RedirectController.class})
class UrlControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UrlService urlService;

    @MockitoBean
    private RateLimiter rateLimiter;

    private static final ShortUrlResponse SAMPLE = new ShortUrlResponse(
            "abc1234", "http://localhost:8080/abc1234", "https://example.com",
            Instant.parse("2026-12-01T12:00:00Z"), null, 3);

    @BeforeEach
    void allowByDefault() {
        when(rateLimiter.tryAcquire(anyString())).thenReturn(new RateLimiter.Decision(true, 30, 29, 60));
    }

    @Test
    void createReturns201WithLocation() throws Exception {
        when(urlService.create(any(CreateShortUrlRequest.class))).thenReturn(SAMPLE);

        mvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/urls/abc1234"))
                .andExpect(header().string("X-RateLimit-Remaining", "29"))
                .andExpect(jsonPath("$.code").value("abc1234"))
                .andExpect(jsonPath("$.shortUrl").value("http://localhost:8080/abc1234"));
    }

    @Test
    void createValidatesBody() throws Exception {
        mvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"\",\"expiresInDays\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation failed"))
                .andExpect(jsonPath("$.errors.url").exists())
                .andExpect(jsonPath("$.errors.expiresInDays").exists());

        verify(urlService, never()).create(any());
    }

    @Test
    void createWithMalformedJsonIs400() throws Exception {
        mvc.perform(post("/api/urls").contentType(MediaType.APPLICATION_JSON).content("{oops"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicateAliasIs409() throws Exception {
        when(urlService.create(any())).thenThrow(new AliasAlreadyExistsException("taken"));

        mvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"customAlias\":\"taken\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void rateLimitedRequestIs429() throws Exception {
        when(rateLimiter.tryAcquire(anyString())).thenReturn(new RateLimiter.Decision(false, 30, 0, 42));

        mvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(jsonPath("$.status").value(429));

        verify(urlService, never()).create(any());
    }

    @Test
    void statsReturnsDetails() throws Exception {
        when(urlService.getStats("abc1234")).thenReturn(SAMPLE);

        mvc.perform(get("/api/urls/abc1234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clickCount").value(3));
    }

    @Test
    void deleteReturns204() throws Exception {
        mvc.perform(delete("/api/urls/abc1234")).andExpect(status().isNoContent());
        verify(urlService).delete("abc1234");
    }

    @Test
    void redirectReturns302ToOriginalUrl() throws Exception {
        when(urlService.resolve("abc1234")).thenReturn("https://example.com/target");

        mvc.perform(get("/abc1234"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/target"));
    }

    @Test
    void redirectUnknownCodeIs404() throws Exception {
        when(urlService.resolve("missing")).thenThrow(new ShortUrlNotFoundException("missing"));

        mvc.perform(get("/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail", containsString("missing")));
    }

    @Test
    void redirectExpiredCodeIs410() throws Exception {
        doThrow(new ShortUrlExpiredException("old0001")).when(urlService).resolve("old0001");

        mvc.perform(get("/old0001")).andExpect(status().isGone());
    }
}
