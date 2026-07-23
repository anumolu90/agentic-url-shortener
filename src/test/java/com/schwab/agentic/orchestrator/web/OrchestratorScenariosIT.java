package com.schwab.agentic.orchestrator.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end proof, through the real REST control plane, that each of the
 * three required demonstration scenarios behaves as documented in
 * docs/scenarios/*.md. This is the automated equivalent of the manual curl
 * walkthrough used during development.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OrchestratorScenariosIT {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    ObjectMapper objectMapper;

    private JsonNode triggerRun(String scenarioId) throws Exception {
        MvcResult result = mockMvc.perform(post("/orchestrator/runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenarioId\":\"" + scenarioId + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode decideApproval(String runId, String stageId, String decision, String comment) throws Exception {
        MvcResult result = mockMvc.perform(post("/orchestrator/runs/" + runId + "/approvals/" + stageId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"" + decision + "\",\"approver\":\"test@schwab\",\"comment\":\"" + comment + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void greenfieldScenarioPausesForReleaseApprovalThenCompletes() throws Exception {
        JsonNode triggered = triggerRun("greenfield-qr-code");
        assertThat(triggered.get("runStatus").asText()).isEqualTo("AWAITING_APPROVAL");
        String runId = triggered.get("runId").asText();

        JsonNode afterApproval = decideApproval(runId, "release", "APPROVED", "looks good");
        assertThat(afterApproval.get("runStatus").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void brownfieldScenarioPausesBeforeImplementationThenCompletesWithOneRetry() throws Exception {
        JsonNode triggered = triggerRun("brownfield-expiry-fix");
        assertThat(triggered.get("runStatus").asText()).isEqualTo("AWAITING_APPROVAL");
        String runId = triggered.get("runId").asText();

        JsonNode pending = triggered.get("pendingApprovals");
        assertThat(pending.get(0).get("stageId").asText()).isEqualTo("implementation");

        JsonNode afterApproval = decideApproval(runId, "implementation", "APPROVED", "reviewed");
        assertThat(afterApproval.get("runStatus").asText()).isEqualTo("COMPLETED");

        MvcResult metricsResult = mockMvc.perform(get("/orchestrator/runs/" + runId + "/metrics"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode metrics = objectMapper.readTree(metricsResult.getResponse().getContentAsString());
        JsonNode testingStage = null;
        for (JsonNode stage : metrics.get("stages")) {
            if (stage.get("stageId").asText().equals("testing")) {
                testingStage = stage;
            }
        }
        assertThat(testingStage).isNotNull();
        assertThat(testingStage.get("retries").asInt()).isEqualTo(1);
        assertThat(testingStage.get("succeeded").asBoolean()).isTrue();
    }

    @Test
    void ambiguousScenarioResolvesInterpretationThenHaltsViaRollbackAfterUnrecoverableFailure() throws Exception {
        JsonNode triggered = triggerRun("ambiguous-analytics-improvement");
        assertThat(triggered.get("runStatus").asText()).isEqualTo("AWAITING_APPROVAL");
        String runId = triggered.get("runId").asText();
        assertThat(triggered.get("pendingApprovals").get(0).get("stageId").asText()).isEqualTo("requirements");

        JsonNode afterApproval = decideApproval(runId, "requirements", "APPROVED", "A");
        assertThat(afterApproval.get("runStatus").asText()).isEqualTo("HALTED");
        assertThat(afterApproval.get("haltReason").asText()).contains("testing");

        // Design and Implementation succeeded (implementation via fallback) but were rolled back
        // when the unrecoverable Testing failure triggered safe-stop.
        for (JsonNode stage : afterApproval.get("stages")) {
            String id = stage.get("id").asText();
            if (id.equals("design") || id.equals("implementation")) {
                assertThat(stage.get("status").asText()).isEqualTo("ROLLED_BACK");
            }
            if (id.equals("testing")) {
                assertThat(stage.get("status").asText()).isEqualTo("FAILED");
            }
        }

        MvcResult auditResult = mockMvc.perform(get("/orchestrator/runs/" + runId + "/audit"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode audit = objectMapper.readTree(auditResult.getResponse().getContentAsString());
        boolean sawReplan = false, sawPolicyViolation = false, sawFallback = false, sawSafeStop = false;
        for (JsonNode event : audit) {
            String type = event.get("type").asText();
            sawReplan |= type.equals("REPLAN_TRIGGERED");
            sawPolicyViolation |= type.equals("POLICY_VIOLATION");
            sawFallback |= type.equals("STAGE_FALLBACK_USED");
            sawSafeStop |= type.equals("SAFE_STOP_TRIGGERED");
        }
        assertThat(sawReplan).as("expected a REPLAN_TRIGGERED audit event").isTrue();
        assertThat(sawPolicyViolation).as("expected a POLICY_VIOLATION audit event").isTrue();
        assertThat(sawFallback).as("expected a STAGE_FALLBACK_USED audit event").isTrue();
        assertThat(sawSafeStop).as("expected a SAFE_STOP_TRIGGERED audit event").isTrue();
    }

    @Test
    void scenariosEndpointListsAllThreeRequiredScenarios() throws Exception {
        MvcResult result = mockMvc.perform(get("/orchestrator/scenarios"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode scenarios = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(scenarios).hasSize(3);
    }
}
