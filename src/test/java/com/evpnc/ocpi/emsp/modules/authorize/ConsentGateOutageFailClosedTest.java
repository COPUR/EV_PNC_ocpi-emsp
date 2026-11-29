package com.evpnc.ocpi.emsp.modules.authorize;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.consent.ConsentGatePort;
import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.evpnc.ocpi.emsp.modules.tokens.TokenService;
import com.evpnc.ocpi.emsp.support.OcpiTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class ConsentGateOutageFailClosedTest {

    @TestConfiguration
    static class FailingConsentGateConfig {

        @Bean
        @Primary
        ConsentGatePort failingConsentGatePort() {
            return request -> {
                throw new IllegalStateException("Simulated PDP timeout");
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CredentialsService credentialsService;

    @Autowired
    private TokenService tokenService;

    @Test
    void authorizeFailsClosedWithoutMintingPaymentIdWhenConsentGateThrows() throws Exception {
        String tenantId = OcpiTestFixtures.uniqueId("tnt-outage");
        String partnerId = OcpiTestFixtures.uniqueId("cpo-outage");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenA = OcpiTestFixtures.provisionPartnerTokenA(
                credentialsService, partnerId, tenantId, "TR", partyId);

        String regBody = objectMapper.writeValueAsString(Map.of(
                "token", "cpo-callback-token",
                "url", "https://cpo.example/ocpi/versions",
                "roles", List.of(Map.of(
                        "role", "CPO",
                        "party_id", partyId,
                        "country_code", "TR",
                        "business_details", Map.of("name", "Outage CPO", "website", "https://cpo.example")))));
        MvcResult regRes = mockMvc.perform(post("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regBody))
                .andExpect(status().isOk())
                .andReturn();
        String tokenC = objectMapper.readTree(regRes.getResponse().getContentAsString())
                .get("data").get("token").asString();

        String tokenUid = OcpiTestFixtures.uniqueId("tok-out");
        tokenService.upsertToken(
                tenantId,
                OcpiTestFixtures.uniqueId("drv-out"),
                new TokenDto("TR", "EVP", tokenUid, "RFID", "TREVP00001",
                        "TR-RFID", "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-out",
                "00-33333333333333333333333333333333-3333333333333333-01");

        String authBody = objectMapper.writeValueAsString(Map.of(
                "token_uid", tokenUid,
                "location_id", "loc-9",
                "evse_uids", List.of("evse-9")));

        mockMvc.perform(post("/ocpi/2.2.1/authorize")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(authBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowed").value("NOT_ALLOWED"))
                .andExpect(jsonPath("$.data.authorization_reference").doesNotExist())
                .andExpect(jsonPath("$.data.info.text").value("Consent gate denied (PDP_UNAVAILABLE_FAIL_CLOSED)"));
    }
}
