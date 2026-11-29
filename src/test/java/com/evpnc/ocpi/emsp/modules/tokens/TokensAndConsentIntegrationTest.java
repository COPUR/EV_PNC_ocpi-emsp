package com.evpnc.ocpi.emsp.modules.tokens;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class TokensAndConsentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CredentialsService credentialsService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private ConsentGrantSyncService consentSyncService;

    @Autowired
    private RoamingOutboxBus outboxBus;

    @Test
    void enforcesRcGate001SelectiveVisibilityAndRcGate004GrantRevocation() throws Exception {
        String tenantId = OcpiTestFixtures.uniqueId("tnt");
        String partnerA = OcpiTestFixtures.uniqueId("cpoA");
        String partnerB = OcpiTestFixtures.uniqueId("cpoB");
        String partyA = OcpiTestFixtures.uniquePartyId();
        String partyB = OcpiTestFixtures.uniquePartyId();
        String tokenCA = registerPartner(partnerA, tenantId, "TR", partyA);
        String tokenCB = registerPartner(partnerB, tenantId, "TR", partyB);

        String driverRef = OcpiTestFixtures.uniqueId("drv");
        String rfidUid = OcpiTestFixtures.uniqueId("rfid");
        String emaidUid = OcpiTestFixtures.uniqueId("em");
        String contractEmaid = "TREVP" + OcpiTestFixtures.uniquePartyId() + "001";

        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", rfidUid, "RFID", contractEmaid,
                        "TR-RFID-1", "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-tok-1",
                "00-11111111111111111111111111111111-1111111111111111-01");

        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", emaidUid, "EMAID", contractEmaid,
                        null, "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-tok-2",
                "00-11111111111111111111111111111111-1111111111111111-01");

        String grantId = OcpiTestFixtures.uniqueId("grt");
        consentSyncService.upsertGrant(
                grantId, tenantId, driverRef, partnerA,
                ConsentPurpose.ROAMING_TOKEN_SYNC, "ACTIVE", true, 1L,
                Instant.now().plusSeconds(3600), Instant.now());

        // Partner A sees RFID token (EMAID never pushed)
        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenCA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].uid").value(rfidUid));

        // Partner B has no consent grant -> sees 0 tokens
        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenCB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        // RC-GATE-004: Revoke grant -> emits token-changed and immediately hides from Partner A
        consentSyncService.revokeGrant(
                grantId,
                "DRIVER_WITHDREW_CONSENT",
                "corr-rev-1",
                "00-11111111111111111111111111111111-1111111111111111-01");

        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenCA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        List<OutboxRecord> tokenEvents = outboxBus.findByTopicAndKey(OutboxTopic.TOKEN_CHANGED, rfidUid);
        assertThat(tokenEvents).hasSize(2);
        assertThat(tokenEvents.getLast().payloadJson()).contains("DRIVER_WITHDREW_CONSENT");
    }

    @Test
    void enforcesRcGate002FailClosedAuthorizePolicyHookAndEmaidRevocation() throws Exception {
        String tenantId = OcpiTestFixtures.uniqueId("tnt-auth");
        String partnerId = OcpiTestFixtures.uniqueId("cpo-auth");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner(partnerId, tenantId, "TR", partyId);

        String driverRef = OcpiTestFixtures.uniqueId("drv-auth");
        String emaidTokenUid = OcpiTestFixtures.uniqueId("em-tok");
        String emaid = "TREVP" + OcpiTestFixtures.uniquePartyId() + "999";

        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", emaidTokenUid, "EMAID", emaid,
                        null, "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-auth-1",
                "00-22222222222222222222222222222222-2222222222222222-01");

        String authRequestBody = objectMapper.writeValueAsString(Map.of(
                "location_id", "loc-101",
                "evse_uids", List.of("evse-101")));

        // 1. Fail-closed when no consent grant exists
        mockMvc.perform(post("/ocpi/2.2.1/tokens/" + emaidTokenUid + "/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authRequestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("NOT_ALLOWED"))
                .andExpect(jsonPath("$.data.authorization_reference").doesNotExist());

        // 2. Grant active consent, but stale cache (> 900s) -> still fail-closed
        String grantId = OcpiTestFixtures.uniqueId("grt-auth");
        consentSyncService.upsertGrant(
                grantId, tenantId, driverRef, partnerId,
                ConsentPurpose.ROAMING_AUTHORIZATION, "ACTIVE", true, 1L,
                Instant.now().plusSeconds(3600), Instant.now().minusSeconds(1200));

        mockMvc.perform(post("/ocpi/2.2.1/tokens/" + emaidTokenUid + "/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authRequestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("NOT_ALLOWED"))
                .andExpect(jsonPath("$.data.authorization_reference").doesNotExist());

        // 3. Fresh active consent, but blocked by policy hook -> denied without paymentId
        consentSyncService.upsertGrant(
                grantId, tenantId, driverRef, partnerId,
                ConsentPurpose.ROAMING_AUTHORIZATION, "ACTIVE", true, 2L,
                Instant.now().plusSeconds(3600), Instant.now());
        consentSyncService.upsertDriverPolicy(driverRef, tenantId, true, 50000L, "TRY", "TR");

        mockMvc.perform(post("/ocpi/2.2.1/tokens/" + emaidTokenUid + "/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authRequestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("BLOCKED"))
                .andExpect(jsonPath("$.data.authorization_reference").doesNotExist());

        // 4. Policy allows + consent PERMIT -> ALLOWED and mints paymentId
        consentSyncService.upsertDriverPolicy(driverRef, tenantId, false, 50000L, "TRY", "TR");

        MvcResult allowedRes = mockMvc.perform(post("/ocpi/2.2.1/tokens/" + emaidTokenUid + "/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authRequestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("ALLOWED"))
                .andExpect(jsonPath("$.data.authorization_reference").isNotEmpty())
                .andReturn();

        String paymentId = objectMapper.readTree(allowedRes.getResponse().getContentAsString())
                .get("data").get("authorization_reference").asString();
        assertThat(paymentId).startsWith("pay_");

        // 5. RC-GATE-004 EMAID revocation invalidates token and blocks future authorize
        int revokedCount = tokenService.revokeByEmaid(
                emaid,
                "PNC_CONTRACT_REVOKED",
                "corr-emaid-rev",
                "00-22222222222222222222222222222222-2222222222222222-01");
        assertThat(revokedCount).isEqualTo(1);

        mockMvc.perform(post("/ocpi/2.2.1/tokens/" + emaidTokenUid + "/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authRequestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("BLOCKED"))
                .andExpect(jsonPath("$.data.authorization_reference").doesNotExist());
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
