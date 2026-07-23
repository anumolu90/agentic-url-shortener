package com.schwab.agentic.orchestrator.observability;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

public class StageMetric {
    public final AtomicInteger attempts = new AtomicInteger();
    public final AtomicInteger retries = new AtomicInteger();
    public volatile Instant firstFailureAt;
    public volatile Instant recoveredAt;
    public volatile long durationMillis;
    public volatile boolean succeeded;
    public volatile boolean rolledBack;
}
