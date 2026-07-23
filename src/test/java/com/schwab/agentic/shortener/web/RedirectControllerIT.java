package com.schwab.agentic.shortener.web;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end HTTP-level coverage of create -> redirect -> analytics -> qrcode,
 * plus the 410-vs-404 distinction the brownfield scenario introduced. This is
 * the authoritative test the orchestrator's brownfield Testing-stage artifact
 * points to.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class RedirectControllerIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void createRedirectAnalyticsAndQrCodeRoundTrip() throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com/landing-page\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String code = created.get("code").asText();

        mockMvc.perform(get("/" + code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/landing-page"));

        mockMvc.perform(get("/api/urls/" + code + "/analytics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks").value(1));

        MvcResult qr = mockMvc.perform(get("/api/urls/" + code + "/qrcode"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn();
        assertThat(qr.getResponse().getContentAsByteArray()).isNotEmpty();
    }

    @Test
    void unknownCodeReturns404() throws Exception {
        mockMvc.perform(get("/doesnotexist9"))
                .andExpect(status().isNotFound());
    }

    @Test
    void expiredCodeReturns410NotFoundStyleCode() throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com/expiring-soon\",\"ttlSeconds\":1}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String code = created.get("code").asText();

        Thread.sleep(1500);

        mockMvc.perform(get("/" + code))
                .andExpect(status().isGone());
    }

    @Test
    void idempotencyKeyReplayReturnsSameCode() throws Exception {
        String body = "{\"longUrl\":\"https://example.com/idem-target\"}";

        MvcResult first = mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "it-key-1")
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        MvcResult second = mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "it-key-1")
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        String code1 = objectMapper.readTree(first.getResponse().getContentAsString()).get("code").asText();
        String code2 = objectMapper.readTree(second.getResponse().getContentAsString()).get("code").asText();
        assertThat(code1).isEqualTo(code2);
    }

    @Test
    void customAliasConflictReturns409() throws Exception {
        mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com/one\",\"customAlias\":\"dupealias\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com/two\",\"customAlias\":\"dupealias\"}"))
                .andExpect(status().isConflict());
    }
}
