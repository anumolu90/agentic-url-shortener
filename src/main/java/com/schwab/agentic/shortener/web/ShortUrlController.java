package com.schwab.agentic.shortener.web;

import com.schwab.agentic.shortener.dto.AnalyticsResponse;
import com.schwab.agentic.shortener.dto.CreateUrlRequest;
import com.schwab.agentic.shortener.dto.ShortUrlResponse;
import com.schwab.agentic.shortener.model.ShortUrl;
import com.schwab.agentic.shortener.service.QrCodeService;
import com.schwab.agentic.shortener.service.ShortUrlService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/urls")
public class ShortUrlController {

    private final ShortUrlService shortUrlService;
    private final QrCodeService qrCodeService;

    public ShortUrlController(ShortUrlService shortUrlService, QrCodeService qrCodeService) {
        this.shortUrlService = shortUrlService;
        this.qrCodeService = qrCodeService;
    }

    @PostMapping
    public ResponseEntity<ShortUrlResponse> create(@Valid @RequestBody CreateUrlRequest request,
                                                    @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                    HttpServletRequest httpRequest) {
        ShortUrl created = shortUrlService.createShortUrl(request, idempotencyKey);
        String baseUrl = baseUrl(httpRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(ShortUrlResponse.from(created, baseUrl));
    }

    @GetMapping("/{code}")
    public ResponseEntity<ShortUrlResponse> get(@PathVariable String code, HttpServletRequest httpRequest) {
        ShortUrl shortUrl = shortUrlService.resolve(code);
        return ResponseEntity.ok(ShortUrlResponse.from(shortUrl, baseUrl(httpRequest)));
    }

    @GetMapping("/{code}/analytics")
    public ResponseEntity<AnalyticsResponse> analytics(@PathVariable String code) {
        return ResponseEntity.ok(shortUrlService.getAnalytics(code));
    }

    @GetMapping(value = "/{code}/qrcode", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qrCode(@PathVariable String code, HttpServletRequest httpRequest) {
        ShortUrl shortUrl = shortUrlService.getForQrCode(code);
        byte[] png = qrCodeService.generatePng(baseUrl(httpRequest) + "/" + shortUrl.getCode());
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(png);
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Void> deactivate(@PathVariable String code) {
        shortUrlService.deactivate(code);
        return ResponseEntity.noContent().build();
    }

    private String baseUrl(HttpServletRequest request) {
        return request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort();
    }
}
