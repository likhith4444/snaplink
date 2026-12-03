package com.likhith.snaplink.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.likhith.snaplink.config.AppProperties;
import com.likhith.snaplink.domain.ShortUrl;
import com.likhith.snaplink.repository.ShortUrlRepository;
import com.likhith.snaplink.service.Exceptions.AliasAlreadyExistsException;
import com.likhith.snaplink.service.Exceptions.InvalidUrlException;
import com.likhith.snaplink.service.Exceptions.ShortUrlExpiredException;
import com.likhith.snaplink.service.Exceptions.ShortUrlNotFoundException;
import com.likhith.snaplink.web.dto.CreateShortUrlRequest;
import com.likhith.snaplink.web.dto.ShortUrlResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class UrlServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    @Mock
    private ShortUrlRepository repository;
    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private CodeGenerator codeGenerator;

    private SimpleMeterRegistry meters;
    private UrlService service;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(repository.saveAndFlush(any(ShortUrl.class))).thenAnswer(inv -> inv.getArgument(0));
        meters = new SimpleMeterRegistry();
        AppProperties props = new AppProperties("https://snap.link", 7, new AppProperties.RateLimit(30));
        service = new UrlService(repository, redis, codeGenerator, props,
                Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    // ------------------------------------------------------------- create

    @Test
    void createsShortUrlWithGeneratedCode() {
        when(codeGenerator.generate()).thenReturn("abc1234");
        when(repository.existsByCode("abc1234")).thenReturn(false);

        ShortUrlResponse response = service.create(new CreateShortUrlRequest("https://example.com/page", null, null));

        assertThat(response.code()).isEqualTo("abc1234");
        assertThat(response.shortUrl()).isEqualTo("https://snap.link/abc1234");
        assertThat(response.originalUrl()).isEqualTo("https://example.com/page");
        assertThat(response.expiresAt()).isNull();
        assertThat(meters.counter("snaplink.urls.created").count()).isEqualTo(1.0);
    }

    @Test
    void retriesWhenGeneratedCodeCollides() {
        when(codeGenerator.generate()).thenReturn("taken01", "fresh01");
        when(repository.existsByCode("taken01")).thenReturn(true);
        when(repository.existsByCode("fresh01")).thenReturn(false);

        ShortUrlResponse response = service.create(new CreateShortUrlRequest("https://example.com", null, null));

        assertThat(response.code()).isEqualTo("fresh01");
    }

    @Test
    void setsExpiryFromDays() {
        when(codeGenerator.generate()).thenReturn("exp0001");

        ShortUrlResponse response = service.create(new CreateShortUrlRequest("https://example.com", null, 7));

        assertThat(response.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    }

    @Test
    void usesCustomAlias() {
        when(repository.existsByCode("my-link")).thenReturn(false);

        ShortUrlResponse response = service.create(new CreateShortUrlRequest("https://example.com", "my-link", null));

        assertThat(response.code()).isEqualTo("my-link");
        verify(codeGenerator, never()).generate();
    }

    @Test
    void rejectsTakenAlias() {
        when(repository.existsByCode("my-link")).thenReturn(true);

        assertThatThrownBy(() -> service.create(new CreateShortUrlRequest("https://example.com", "my-link", null)))
                .isInstanceOf(AliasAlreadyExistsException.class);
    }

    @Test
    void mapsUniqueConstraintRaceToConflict() {
        when(repository.existsByCode("my-link")).thenReturn(false);
        when(repository.saveAndFlush(any(ShortUrl.class))).thenThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service.create(new CreateShortUrlRequest("https://example.com", "my-link", null)))
                .isInstanceOf(AliasAlreadyExistsException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "has space", "api", "Actuator", "bad$char"})
    void rejectsInvalidOrReservedAliases(String alias) {
        assertThatThrownBy(() -> service.create(new CreateShortUrlRequest("https://example.com", alias, null)))
                .isInstanceOf(InvalidUrlException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example.com", "javascript:alert(1)", "not a url", "https://", "https://snap.link/abc"})
    void rejectsInvalidUrls(String url) {
        assertThatThrownBy(() -> service.create(new CreateShortUrlRequest(url, null, null)))
                .isInstanceOf(InvalidUrlException.class);
    }

    // ------------------------------------------------------------ resolve

    @Test
    void resolvesFromCacheWithoutHittingDatabaseLookup() {
        when(valueOps.get("url:abc1234")).thenReturn("https://example.com");

        assertThat(service.resolve("abc1234")).isEqualTo("https://example.com");

        verify(repository, never()).findByCode(anyString());
        verify(repository).incrementClickCount("abc1234");
        assertThat(meters.counter("snaplink.redirects", "cache", "hit").count()).isEqualTo(1.0);
    }

    @Test
    void cacheMissLoadsFromDatabaseAndPopulatesCache() {
        when(valueOps.get("url:abc1234")).thenReturn(null);
        when(repository.findByCode("abc1234"))
                .thenReturn(Optional.of(new ShortUrl("abc1234", "https://example.com", NOW, null)));

        assertThat(service.resolve("abc1234")).isEqualTo("https://example.com");

        verify(valueOps).set("url:abc1234", "https://example.com", UrlService.MAX_CACHE_TTL);
        verify(repository).incrementClickCount("abc1234");
        assertThat(meters.counter("snaplink.redirects", "cache", "miss").count()).isEqualTo(1.0);
    }

    @Test
    void cacheTtlNeverOutlivesLinkExpiry() {
        Instant expiresSoon = NOW.plus(Duration.ofMinutes(10));
        when(repository.findByCode("soon001"))
                .thenReturn(Optional.of(new ShortUrl("soon001", "https://example.com", NOW, expiresSoon)));

        service.resolve("soon001");

        verify(valueOps).set(eq("url:soon001"), eq("https://example.com"), eq(Duration.ofMinutes(10)));
    }

    @Test
    void expiredLinkIsGone() {
        when(repository.findByCode("old0001"))
                .thenReturn(Optional.of(new ShortUrl("old0001", "https://example.com",
                        NOW.minus(Duration.ofDays(10)), NOW.minus(Duration.ofDays(1)))));

        assertThatThrownBy(() -> service.resolve("old0001")).isInstanceOf(ShortUrlExpiredException.class);
        verify(repository, never()).incrementClickCount(anyString());
    }

    @Test
    void unknownCodeIsNotFound() {
        when(repository.findByCode("nope000")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve("nope000")).isInstanceOf(ShortUrlNotFoundException.class);
    }

    @Test
    void fallsBackToDatabaseWhenRedisIsDown() {
        when(valueOps.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        when(repository.findByCode("abc1234"))
                .thenReturn(Optional.of(new ShortUrl("abc1234", "https://example.com", NOW, null)));
        doThrow(new RedisConnectionFailureException("down"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));

        assertThat(service.resolve("abc1234")).isEqualTo("https://example.com");
    }

    // ------------------------------------------------------- stats/delete

    @Test
    void deleteEvictsCache() {
        when(repository.deleteByCode("abc1234")).thenReturn(1);

        service.delete("abc1234");

        verify(redis).delete("url:abc1234");
    }

    @Test
    void deleteUnknownCodeIsNotFound() {
        when(repository.deleteByCode("nope000")).thenReturn(0);

        assertThatThrownBy(() -> service.delete("nope000")).isInstanceOf(ShortUrlNotFoundException.class);
    }

    @Test
    void statsReturnClickCount() {
        when(repository.findByCode("abc1234"))
                .thenReturn(Optional.of(new ShortUrl("abc1234", "https://example.com", NOW, null)));

        assertThat(service.getStats("abc1234").clickCount()).isZero();
    }

    @Test
    void cacheTtlHelper() {
        ShortUrl noExpiry = new ShortUrl("abc1234", "https://example.com", NOW, null);
        assertThat(UrlService.cacheTtl(noExpiry, NOW)).isEqualTo(UrlService.MAX_CACHE_TTL);
    }
}
