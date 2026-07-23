package com.schwab.agentic.orchestrator.web.dto;

import jakarta.validation.constraints.NotBlank;

public record ApprovalDecisionRequest(
        @NotBlank String decision, // "APPROVED" or "REJECTED"
        @NotBlank String approver,
        String comment
) {
}
