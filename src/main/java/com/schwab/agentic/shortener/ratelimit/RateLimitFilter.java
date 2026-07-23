package com.schwab.agentic.shortener.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Applies rate limiting to public, high-traffic endpoints (redirect + create).
 * Orchestrator/actuator endpoints are exempt since they are operator-facing.
 */
@Component
public class RateLimitFilter extends HttpFilter {

    private final RateLimiterService rateLimiterService;

    public RateLimitFilter(RateLimiterService rateLimiterService) {
        this.rateLimiterService = rateLimiterService;
    }

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path = request.getRequestURI();
        boolean rateLimited = path.startsWith("/api/urls") || isShortLinkRedirect(path);

        if (rateLimited) {
            String clientKey = clientKey(request);
            if (!rateLimiterService.tryConsume(clientKey)) {
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"error\":\"rate_limit_exceeded\",\"message\":\"Too many requests, slow down.\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private boolean isShortLinkRedirect(String path) {
        return path.matches("^/[A-Za-z0-9_-]{1,16}$");
    }

    private String clientKey(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
