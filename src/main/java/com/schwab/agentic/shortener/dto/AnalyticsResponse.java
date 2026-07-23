package com.schwab.agentic.shortener.dto;

import java.util.List;
import java.util.Map;

public record AnalyticsResponse(
        String code,
        long totalClicks,
        Map<String, Long> clicksByDay,
        List<ReferrerCount> topReferrers
) {
    public record ReferrerCount(String referrer, long count) {
    }
}
