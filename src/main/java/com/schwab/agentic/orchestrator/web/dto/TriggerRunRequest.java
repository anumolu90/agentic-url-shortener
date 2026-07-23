package com.schwab.agentic.orchestrator.web.dto;

import jakarta.validation.constraints.NotBlank;

public record TriggerRunRequest(@NotBlank String scenarioId) {
}
