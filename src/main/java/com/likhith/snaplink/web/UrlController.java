package com.likhith.snaplink.web;

import java.net.URI;

import com.likhith.snaplink.service.UrlService;
import com.likhith.snaplink.web.dto.CreateShortUrlRequest;
import com.likhith.snaplink.web.dto.ShortUrlResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/urls")
@Tag(name = "Short URLs")
public class UrlController {

    private final UrlService urlService;

    public UrlController(UrlService urlService) {
        this.urlService = urlService;
    }

    @PostMapping
    @Operation(summary = "Create a short URL")
    public ResponseEntity<ShortUrlResponse> create(@Valid @RequestBody CreateShortUrlRequest request) {
        ShortUrlResponse created = urlService.create(request);
        return ResponseEntity.created(URI.create("/api/urls/" + created.code())).body(created);
    }

    @GetMapping("/{code}")
    @Operation(summary = "Get details and click count for a short URL")
    public ShortUrlResponse stats(@PathVariable String code) {
        return urlService.getStats(code);
    }

    @DeleteMapping("/{code}")
    @Operation(summary = "Delete a short URL")
    public ResponseEntity<Void> delete(@PathVariable String code) {
        urlService.delete(code);
        return ResponseEntity.noContent().build();
    }
}
