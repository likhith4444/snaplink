package com.likhith.snaplink.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.likhith.snaplink.config.AppProperties;
import com.likhith.snaplink.domain.ShortUrl;
import com.likhith.snaplink.repository.ShortUrlRepository;
import com.likhith.snaplink.service.Exceptions.AliasAlreadyExistsException;
import com.likhith.snaplink.service.Exceptions.InvalidUrlException;
import com.likhith.snaplink.service.Exceptions.ShortUrlExpiredException;
import com.likhith.snaplink.service.Exceptions.ShortUrlNotFoundException;
import com.likhith.snaplink.web.dto.CreateShortUrlRequest;
import com.likhith.snaplink.web.dto.ShortUrlResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core business logic: creating, resolving and deleting short links.
 *
 * <p>Redirects use a cache-aside pattern: Redis is checked first, PostgreSQL on a
 * miss, and the result is cached with a TTL that never outlives the link's expiry.
 * If Redis is unavailable, the service falls back to the database instead of failing.
 */
@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);

    static final String CACHE_PREFIX = "url:";
    static final Duration MAX_CACHE_TTL = Duration.ofHours(1);
    private static final int MAX_GENERATION_ATTEMPTS = 5;
    private static final Pattern ALIAS_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{3,32}$");
    private static final Set<String> RESERVED = Set.of("api", "actuator", "swagger-ui", "v3", "health", "admin");

    private final ShortUrlRepository repository;
    private final StringRedisTemplate redis;
    private final CodeGenerator codeGenerator;
    private final AppProperties properties;
    private final Clock clock;

    private final Counter createdCounter;
    private final Counter cacheHitCounter;
    private final Counter cacheMissCounter;

    public UrlService(ShortUrlRepository repository,
                      StringRedisTemplate redis,
                      CodeGenerator codeGenerator,
                      AppProperties properties,
                      Clock clock,
                      MeterRegistry meterRegistry) {
        this.repository = repository;
        this.redis = redis;
        this.codeGenerator = codeGenerator;
        this.properties = properties;
        this.clock = clock;
        this.createdCounter = Counter.builder("snaplink.urls.created")
                .description("Short URLs created").register(meterRegistry);
        this.cacheHitCounter = Counter.builder("snaplink.redirects")
                .tag("cache", "hit").description("Redirects served").register(meterRegistry);
        this.cacheMissCounter = Counter.builder("snaplink.redirects")
                .tag("cache", "miss").description("Redirects served").register(meterRegistry);
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public ShortUrlResponse create(CreateShortUrlRequest request) {
        String url = validateUrl(request.url());
        boolean custom = request.customAlias() != null && !request.customAlias().isBlank();
        String code = custom ? validateAlias(request.customAlias().trim()) : generateUniqueCode();

        Instant now = clock.instant();
        Instant expiresAt = request.expiresInDays() == null
                ? null
                : now.plus(Duration.ofDays(request.expiresInDays()));

        ShortUrl saved;
        try {
            saved = repository.saveAndFlush(new ShortUrl(code, url, now, expiresAt));
        } catch (DataIntegrityViolationException e) {
            // Two requests raced for the same alias; the DB unique constraint is the source of truth.
            throw new AliasAlreadyExistsException(code);
        }

        createdCounter.increment();
        log.info("Created short URL code={} custom={}", code, custom);
        return toResponse(saved);
    }

    // ----------------------------------------------------------------- resolve

    /** Returns the original URL for a code and records a click. */
    public String resolve(String code) {
        String cached = cacheGet(code);
        if (cached != null) {
            cacheHitCounter.increment();
            repository.incrementClickCount(code);
            return cached;
        }

        ShortUrl shortUrl = repository.findByCode(code)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));
        Instant now = clock.instant();
        if (shortUrl.isExpired(now)) {
            throw new ShortUrlExpiredException(code);
        }

        cachePut(code, shortUrl.getOriginalUrl(), cacheTtl(shortUrl, now));
        cacheMissCounter.increment();
        repository.incrementClickCount(code);
        return shortUrl.getOriginalUrl();
    }

    // ------------------------------------------------------------ stats/delete

    @Transactional(readOnly = true)
    public ShortUrlResponse getStats(String code) {
        return repository.findByCode(code)
                .map(this::toResponse)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));
    }

    @Transactional
    public void delete(String code) {
        if (repository.deleteByCode(code) == 0) {
            throw new ShortUrlNotFoundException(code);
        }
        cacheEvict(code);
        log.info("Deleted short URL code={}", code);
    }

    // ----------------------------------------------------------------- helpers

    String validateUrl(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new InvalidUrlException("URL must start with http:// or https://");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new InvalidUrlException("URL must include a host");
            }
            if (uri.getHost().equalsIgnoreCase(URI.create(properties.baseUrl()).getHost())) {
                throw new InvalidUrlException("Cannot shorten a SnapLink URL (would create a redirect loop)");
            }
            return uri.toString();
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("Malformed URL: " + e.getReason());
        }
    }

    private String validateAlias(String alias) {
        if (!ALIAS_PATTERN.matcher(alias).matches()) {
            throw new InvalidUrlException("Alias must be 3-32 characters: letters, digits, '-' or '_'");
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            throw new InvalidUrlException("Alias '" + alias + "' is reserved");
        }
        if (repository.existsByCode(alias)) {
            throw new AliasAlreadyExistsException(alias);
        }
        return alias;
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
            String code = codeGenerator.generate();
            if (!repository.existsByCode(code)) {
                return code;
            }
        }
        throw new IllegalStateException("Could not generate a unique code after " + MAX_GENERATION_ATTEMPTS + " attempts");
    }

    static Duration cacheTtl(ShortUrl shortUrl, Instant now) {
        if (shortUrl.getExpiresAt() == null) {
            return MAX_CACHE_TTL;
        }
        Duration untilExpiry = Duration.between(now, shortUrl.getExpiresAt());
        return untilExpiry.compareTo(MAX_CACHE_TTL) < 0 ? untilExpiry : MAX_CACHE_TTL;
    }

    private String cacheGet(String code) {
        try {
            return redis.opsForValue().get(CACHE_PREFIX + code);
        } catch (DataAccessException e) {
            log.warn("Redis unavailable on read, falling back to database: {}", e.getMessage());
            return null;
        }
    }

    private void cachePut(String code, String url, Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            redis.opsForValue().set(CACHE_PREFIX + code, url, ttl);
        } catch (DataAccessException e) {
            log.warn("Redis unavailable on write: {}", e.getMessage());
        }
    }

    private void cacheEvict(String code) {
        try {
            redis.delete(CACHE_PREFIX + code);
        } catch (DataAccessException e) {
            log.warn("Redis unavailable on evict: {}", e.getMessage());
        }
    }

    private ShortUrlResponse toResponse(ShortUrl s) {
        String base = properties.baseUrl().endsWith("/") ? properties.baseUrl() : properties.baseUrl() + "/";
        return new ShortUrlResponse(s.getCode(), base + s.getCode(), s.getOriginalUrl(),
                s.getCreatedAt(), s.getExpiresAt(), s.getClickCount());
    }
}
