package com.evpnc.ocpi.emsp.modules.cdrs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.modules.commands.CommandDtos;
import com.evpnc.ocpi.emsp.modules.commands.CommandService;
import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
import com.evpnc.ocpi.emsp.outbox.OutboxCommand;
import com.evpnc.ocpi.emsp.outbox.OutboxRecord;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
import com.evpnc.ocpi.emsp.support.OcpiTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class CommandsSessionsAndCdrsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CredentialsService credentialsService;

    @Autowired
    private CommandService commandService;

    @Autowired
    private RoamingOutboxBus outboxBus;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void processesCommandCallbackAndRejectsCrossPartnerCallback() throws Exception {
        String partnerId = OcpiTestFixtures.uniqueId("cpo-cmd");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner(partnerId, "tenant-cmd", "TR", partyId);

        String otherPartner = OcpiTestFixtures.uniqueId("cpo-other");
        String otherParty = OcpiTestFixtures.uniquePartyId();
        String otherTokenC = registerPartner(otherPartner, "tenant-cmd", "TR", otherParty);

        CommandDtos.CommandRecord cmd = commandService.initiateCommand(
                partnerId,
                "START_SESSION",
                "tok-1",
                "loc-1",
                "evse-1",
                null,
                "pay_cmd_001");

        String callbackBody = objectMapper.writeValueAsString(Map.of(
                "result", "ACCEPTED",
                "message", List.of(Map.of("language", "en", "text", "Charging started"))));

        mockMvc.perform(post("/ocpi/2.2.1/commands/START_SESSION/" + cmd.commandUid())
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(otherTokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(callbackBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/ocpi/2.2.1/commands/START_SESSION/" + cmd.commandUid())
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(callbackBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("ACCEPTED"));

        mockMvc.perform(get("/ocpi/2.2.1/commands/" + cmd.commandUid())
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.resultMessage").value("Charging started"));
    }

    @Test
    void updatesSessionsAndIngestsCdrsIdempotentlyKeyedByPaymentId() throws Exception {
        String partnerId = OcpiTestFixtures.uniqueId("cpo-sc");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner(partnerId, "tenant-sc", "TR", partyId);

        String sessionId = OcpiTestFixtures.uniqueId("ses");
        String cdrId = OcpiTestFixtures.uniqueId("cdr");
        String paymentId = OcpiTestFixtures.uniqueId("pay");
        Instant start = Instant.parse("2026-11-30T00:00:00Z");
        Instant end = Instant.parse("2026-11-30T00:45:00Z");

        String sessionPutBody = objectMapper.writeValueAsString(Map.ofEntries(
                Map.entry("country_code", "TR"),
                Map.entry("party_id", partyId),
                Map.entry("id", sessionId),
                Map.entry("start_date_time", start.toString()),
                Map.entry("kwh", 12.50),
                Map.entry("cdr_token", Map.of(
                        "country_code", "TR",
                        "party_id", "EVP",
                        "uid", "tok-sc-1",
                        "type", "RFID",
                        "contract_id", "TREVP00077")),
                Map.entry("auth_method", "AUTH_REQUEST"),
                Map.entry("authorization_reference", paymentId),
                Map.entry("location_id", "loc-sc-1"),
                Map.entry("evse_uid", "evse-sc-1"),
                Map.entry("connector_id", "1"),
                Map.entry("currency", "TRY"),
                Map.entry("total_cost", Map.of("excl_vat", 100.00, "incl_vat", 120.00)),
                Map.entry("status", "ACTIVE")));

        mockMvc.perform(put("/ocpi/2.2.1/sessions/TR/" + partyId + "/" + sessionId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sessionPutBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        mockMvc.perform(patch("/ocpi/2.2.1/sessions/TR/" + partyId + "/" + sessionId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "kwh", 24.75,
                                "end_date_time", end.toString(),
                                "total_cost", Map.of("excl_vat", 200.00, "incl_vat", 240.00),
                                "status", "COMPLETED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        List<OutboxRecord> sessionEvents = outboxBus.findByTopicAndKey(OutboxTopic.SESSION_UPDATED, paymentId);
        assertThat(sessionEvents).hasSize(2);
        assertThat(sessionEvents.getLast().headers())
                .containsEntry("ce_type", "ev.roaming.session-updated.v1")
                .containsEntry("correlationid", paymentId)
                .containsEntry("dataclass", "pseudonymous");

        String cdrBody = objectMapper.writeValueAsString(Map.ofEntries(
                Map.entry("country_code", "TR"),
                Map.entry("party_id", partyId),
                Map.entry("id", cdrId),
                Map.entry("start_date_time", start.toString()),
                Map.entry("end_date_time", end.toString()),
                Map.entry("session_id", sessionId),
                Map.entry("cdr_token", Map.of(
                        "country_code", "TR",
                        "party_id", "EVP",
                        "uid", "tok-sc-1",
                        "type", "RFID",
                        "contract_id", "TREVP00077")),
                Map.entry("auth_method", "AUTH_REQUEST"),
                Map.entry("authorization_reference", paymentId),
                Map.entry("cdr_location", Map.of(
                        "id", "loc-sc-1",
                        "evse_uid", "evse-sc-1",
                        "connector_id", "1")),
                Map.entry("currency", "TRY"),
                Map.entry("total_cost", Map.of("excl_vat", 200.00, "incl_vat", 240.00)),
                Map.entry("total_energy", 24.75),
                Map.entry("total_time", 0.75)));

        // First CDR POST -> 201 Created + 1 outbox event keyed by paymentId
        mockMvc.perform(post("/ocpi/2.2.1/cdrs")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cdrBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/ocpi/2.2.1/cdrs/TR/" + partyId + "/" + cdrId))
                .andExpect(jsonPath("$.data.authorization_reference").value(paymentId));

        // Second identical CDR POST -> 200 OK idempotent replay + NO duplicate DB row or outbox event
        mockMvc.perform(post("/ocpi/2.2.1/cdrs")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cdrBody))
                .andExpect(status().isOk())
                .andExpect(header().string("Location", "/ocpi/2.2.1/cdrs/TR/" + partyId + "/" + cdrId));

        List<OutboxRecord> cdrEvents = outboxBus.findByTopicAndKey(OutboxTopic.CDR_RECEIVED, paymentId);
        assertThat(cdrEvents).hasSize(1);
        assertThat(cdrEvents.getFirst().headers())
                .containsEntry("ce_type", "ev.roaming.cdr-received.v1")
                .containsEntry("correlationid", paymentId)
                .containsEntry("dataclass", "pseudonymous");
        assertThat(cdrEvents.getFirst().payloadJson()).contains("\"totalCostInclVatMinor\":24000");

        Integer cdrRowCount = jdbcClient.sql("SELECT COUNT(*) FROM cdrs WHERE authorization_reference = :paymentId")
                .param("paymentId", paymentId)
                .query(Integer.class)
                .single();
        assertThat(cdrRowCount).isEqualTo(1);

        mockMvc.perform(get("/ocpi/2.2.1/cdrs/TR/" + partyId + "/" + cdrId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(cdrId));
    }

    @Test
    void rejectsForbiddenPersonalDataFieldsInOutboxPayloads() {
        assertThatThrownBy(() -> outboxBus.publish(new OutboxCommand(
                OutboxTopic.SESSION_UPDATED,
                "pay_pii_check",
                "TR:EVP:s1",
                "pay_pii_check",
                "00-44444444444444444444444444444444-4444444444444444-01",
                Instant.now(),
                null,
                Map.of("paymentId", "pay_pii_check", "email", "driver@example.invalid"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ADR-0013");
    }

    private String registerPartner(String partnerId, String tenantId, String cc, String partyId) throws Exception {
        String tokenA = OcpiTestFixtures.provisionPartnerTokenA(
                credentialsService, partnerId, tenantId, cc, partyId);
        String regBody = objectMapper.writeValueAsString(Map.of(
                "token", "cpo-callback-token",
                "url", "https://cpo.example/ocpi/versions",
                "roles", List.of(Map.of(
                        "role", "CPO",
                        "party_id", partyId,
                        "country_code", cc,
                        "business_details", Map.of("name", "CPO " + partyId, "website", "https://cpo.example")))));
        MvcResult res = mockMvc.perform(post("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString())
                .get("data").get("token").asString();
    }
}
