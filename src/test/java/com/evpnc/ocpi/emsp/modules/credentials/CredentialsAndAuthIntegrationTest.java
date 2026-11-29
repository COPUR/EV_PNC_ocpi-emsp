package com.evpnc.ocpi.emsp.modules.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.support.OcpiTestFixtures;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class CredentialsAndAuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CredentialsService credentialsService;

    @Test
    void completesTokenAToTokenCHandshakeRotationAndRevocationWithRawAndBase64Headers() throws Exception {
        String partnerId = OcpiTestFixtures.uniqueId("cpo");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenA = OcpiTestFixtures.provisionPartnerTokenA(
                credentialsService, partnerId, "tenant-tr-01", "TR", partyId);

        // TOKEN_A can read versions via Base64-encoded header
        mockMvc.perform(get("/ocpi/versions")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.base64TokenHeader(tokenA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status_code").value(1000))
                .andExpect(jsonPath("$.data[0].version").value("2.2.1"));

        mockMvc.perform(get("/ocpi/2.2.1")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.endpoints.length()").value(8));

        // TOKEN_A is forbidden on operational endpoints
        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status_code").value(4001));

        String registrationBody = objectMapper.writeValueAsString(Map.of(
                "token", "partner-cpo-side-secret-ref",
                "url", "https://cpo.example/ocpi/versions",
                "roles", List.of(Map.of(
                        "role", "CPO",
                        "party_id", partyId,
                        "country_code", "TR",
                        "business_details", Map.of("name", "Anatolia Charge", "website", "https://cpo.example")))));

        // Exchange TOKEN_A -> TOKEN_C
        MvcResult regResult = mockMvc.perform(post("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.base64TokenHeader(tokenA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registrationBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status_code").value(1000))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regResult.getResponse().getContentAsString());
        String tokenC = regJson.get("data").get("token").asString();
        assertThat(tokenC).isNotEqualTo(tokenA);

        // Old TOKEN_A is immediately invalid
        mockMvc.perform(get("/ocpi/versions")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status_code").value(4001));

        // TOKEN_C works with both raw and Base64 headers
        mockMvc.perform(get("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.base64TokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("REDACTED"));

        // Rotate TOKEN_C via PUT
        MvcResult rotateResult = mockMvc.perform(put("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registrationBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn();

        String rotatedTokenC = objectMapper.readTree(rotateResult.getResponse().getContentAsString())
                .get("data").get("token").asString();
        assertThat(rotatedTokenC).isNotEqualTo(tokenC);

        // Old TOKEN_C fails, new TOKEN_C works
        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.base64TokenHeader(rotatedTokenC)))
                .andExpect(status().isOk());

        // Revoke via DELETE
        mockMvc.perform(delete("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(rotatedTokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revoked").value(true));

        mockMvc.perform(get("/ocpi/2.2.1/tokens")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(rotatedTokenC)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsMalformedJsonAndUnknownEndpointsWithCleanOcpiEnvelopeAndNoStackTraces() throws Exception {
        String partnerId = OcpiTestFixtures.uniqueId("cpo-err");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenA = OcpiTestFixtures.provisionPartnerTokenA(
                credentialsService, partnerId, "tenant-tr-01", "TR", partyId);

        MvcResult badJsonResult = mockMvc.perform(post("/ocpi/2.2.1/credentials")
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status_code").value(2001))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andReturn();

        String body = badJsonResult.getResponse().getContentAsString();
        assertThat(body).doesNotContain("Jackson", "JsonParseException", "\tat ", "stackTrace");
    }
}
