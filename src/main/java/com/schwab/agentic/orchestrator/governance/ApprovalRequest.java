package com.schwab.agentic.orchestrator.governance;

import java.time.Instant;

/**
 * A human-approval checkpoint raised for one stage node. The engine will
 * not schedule that node's executor until this request is resolved.
 */
public class ApprovalRequest {

    private final String runId;
    private final String stageId;
    private final String reason;
    private final Instant requestedAt;

    private volatile ApprovalStatus status = ApprovalStatus.PENDING;
    private volatile String approver;
    private volatile String comment;
    private volatile Instant resolvedAt;

    public ApprovalRequest(String runId, String stageId, String reason) {
        this.runId = runId;
        this.stageId = stageId;
        this.reason = reason;
        this.requestedAt = Instant.now();
    }

    public void resolve(ApprovalStatus decision, String approver, String comment) {
        this.status = decision;
        this.approver = approver;
        this.comment = comment;
        this.resolvedAt = Instant.now();
    }

    public String runId() {
        return runId;
    }

    public String stageId() {
        return stageId;
    }

    public String reason() {
        return reason;
    }

    public Instant requestedAt() {
        return requestedAt;
    }

    public ApprovalStatus status() {
        return status;
    }

    public String approver() {
        return approver;
    }

    public String comment() {
        return comment;
    }

    public Instant resolvedAt() {
        return resolvedAt;
    }
}
