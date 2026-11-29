package com.evpnc.ocpi.emsp.modules.locations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
import com.evpnc.ocpi.emsp.outbox.OutboxRecord;
import com.evpnc.ocpi.emsp.outbox.OutboxTopic;
import com.evpnc.ocpi.emsp.outbox.RoamingOutboxBus;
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
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class LocationsAndTariffsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CredentialsService credentialsService;

    @Autowired
    private RoamingOutboxBus outboxBus;

    @Test
    void putsLocationPatchesEvseStatusAndEmitsCloudEventsToOutbox() throws Exception {
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner("loc-cpo", "tenant-loc", "TR", partyId);
        String otherParty = OcpiTestFixtures.uniquePartyId();
        String otherTokenC = registerPartner("loc-other", "tenant-loc", "TR", otherParty);

        String locId = OcpiTestFixtures.uniqueId("loc");
        String evseUid = OcpiTestFixtures.uniqueId("evse");
        String locationBody = objectMapper.writeValueAsString(Map.of(
                "country_code", "TR",
                "party_id", partyId,
                "id", locId,
                "publish", true,
                "name", "Bolu Highway Fast Hub",
                "address", "TEM Otoyolu Km 118",
                "city", "Bolu",
                "country", "TUR",
                "coordinates", Map.of("latitude", "40.7350", "longitude", "31.6061"),
                "evses", List.of(Map.of(
                        "uid", evseUid,
                        "evse_id", "TR*" + partyId + "*E001",
                        "status", "AVAILABLE",
                        "connectors", List.of(Map.of(
                                "id", "1",
                                "standard", "IEC_62196_T2_COMBO",
                                "format", "CABLE",
                                "power_type", "DC",
                                "max_voltage", 920,
                                "max_amperage", 400))))));

        mockMvc.perform(put("/ocpi/2.2.1/locations/TR/" + partyId + "/" + locId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .header("X-Correlation-ID", "corr-loc-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(locationBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status_code").value(1000))
                .andExpect(jsonPath("$.data.id").value(locId));

        String locationUid = "TR:" + partyId + ":" + locId;
        List<OutboxRecord> locEvents = outboxBus.findByTopicAndKey(OutboxTopic.LOCATION_CHANGED, locationUid);
        assertThat(locEvents).hasSize(1);
        assertThat(locEvents.getFirst().headers())
                .containsEntry("ce_type", "ev.roaming.location-changed.v1")
                .containsEntry("ce_source", "urn:evpnc:ocpi-emsp")
                .containsEntry("dataclass", "public")
                .containsKeys("ce_id", "ce_time", "ce_subject", "traceparent", "correlationid");

        // Patch EVSE status
        mockMvc.perform(patch("/ocpi/2.2.1/locations/TR/" + partyId + "/" + locId + "/" + evseUid)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "CHARGING"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CHARGING"));

        List<OutboxRecord> evseEvents = outboxBus.findByTopicAndKey(OutboxTopic.EVSE_STATUS_CHANGED, evseUid);
        assertThat(evseEvents).hasSize(1);
        assertThat(evseEvents.getFirst().payloadJson()).contains("\"status\":\"CHARGING\"");

        // Cross-partner IDOR is blocked
        mockMvc.perform(get("/ocpi/2.2.1/locations/TR/" + partyId + "/" + locId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(otherTokenC)))
                .andExpect(status().isForbidden());
    }

    @Test
    void putsReadsAndDeletesTariffWithOutboxEvents() throws Exception {
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner("trf-cpo", "tenant-trf", "TR", partyId);
        String tariffId = OcpiTestFixtures.uniqueId("trf");

        String tariffBody = objectMapper.writeValueAsString(Map.of(
                "country_code", "TR",
                "party_id", partyId,
                "id", tariffId,
                "currency", "TRY",
                "type", "REGULAR",
                "elements", List.of(Map.of(
                        "price_components", List.of(Map.of(
                                "type", "ENERGY",
                                "price", 9.95,
                                "vat", 20.0,
                                "step_size", 1))))));

        mockMvc.perform(put("/ocpi/2.2.1/tariffs/TR/" + partyId + "/" + tariffId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tariffBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currency").value("TRY"));

        mockMvc.perform(get("/ocpi/2.2.1/tariffs/TR/" + partyId + "/" + tariffId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(tariffId));

        mockMvc.perform(delete("/ocpi/2.2.1/tariffs/TR/" + partyId + "/" + tariffId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true));

        String tariffUid = "TR:" + partyId + ":" + tariffId;
        List<OutboxRecord> tariffEvents = outboxBus.findByTopicAndKey(OutboxTopic.TARIFF_CHANGED, tariffUid);
        assertThat(tariffEvents).hasSize(2);
        assertThat(tariffEvents.get(0).payloadJson()).contains("\"active\":true");
        assertThat(tariffEvents.get(1).payloadJson()).contains("\"active\":false");

        mockMvc.perform(get("/ocpi/2.2.1/tariffs/TR/" + partyId + "/" + tariffId)
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isNotFound());
    }

    private String registerPartner(String prefix, String tenantId, String cc, String partyId) throws Exception {
        String partnerId = OcpiTestFixtures.uniqueId(prefix);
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
