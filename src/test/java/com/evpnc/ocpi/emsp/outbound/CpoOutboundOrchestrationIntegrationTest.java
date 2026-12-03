package com.evpnc.ocpi.emsp.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.evpnc.ocpi.emsp.consent.ConsentPurpose;
import com.evpnc.ocpi.emsp.modules.credentials.CredentialsService;
import com.evpnc.ocpi.emsp.modules.tokens.ConsentGrantSyncService;
import com.evpnc.ocpi.emsp.modules.tokens.TokenDto;
import com.evpnc.ocpi.emsp.modules.tokens.TokenService;
import com.evpnc.ocpi.emsp.support.OcpiTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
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
class CpoOutboundOrchestrationIntegrationTest {

    private static final String TRACEPARENT = "00-66666666666666666666666666666666-6666666666666666-01";

    @TestConfiguration
    static class StubOutboundConfig {

        @Bean
        @Primary
        RecordingCpoOutboundPort recordingCpoOutboundPort() {
            return new RecordingCpoOutboundPort();
        }
    }

    static class RecordingCpoOutboundPort implements CpoOutboundPort {

        private final List<OutboundOcpiDtos.StartSessionRequest> startRequests = new ArrayList<>();
        private final List<OutboundOcpiDtos.StopSessionRequest> stopRequests = new ArrayList<>();
        private final List<TokenDto> pushedTokens = new ArrayList<>();
        private final List<String> patchedTokenUids = new ArrayList<>();
        private final AtomicBoolean failWithCircuitOpen = new AtomicBoolean(false);

        void reset() {
            startRequests.clear();
            stopRequests.clear();
            pushedTokens.clear();
            patchedTokenUids.clear();
            failWithCircuitOpen.set(false);
        }

        void setFailWithCircuitOpen(boolean fail) {
            failWithCircuitOpen.set(fail);
        }

        @Override
        public OutboundOcpiDtos.CommandResponseDto dispatchStartSession(
                CpoEndpointTarget target,
                OutboundOcpiDtos.StartSessionRequest request,
                String correlationId,
                String traceparent) {
            if (failWithCircuitOpen.get()) {
                throw OutboundCpoException.circuitOpen(target.partnerId(), "COMMAND_START_SESSION", null);
            }
            startRequests.add(request);
            return new OutboundOcpiDtos.CommandResponseDto("ACCEPTED", 30, List.of());
        }

        @Override
        public OutboundOcpiDtos.CommandResponseDto dispatchStopSession(
                CpoEndpointTarget target,
                OutboundOcpiDtos.StopSessionRequest request,
                String correlationId,
                String traceparent) {
            if (failWithCircuitOpen.get()) {
                throw OutboundCpoException.circuitOpen(target.partnerId(), "COMMAND_STOP_SESSION", null);
            }
            stopRequests.add(request);
            return new OutboundOcpiDtos.CommandResponseDto("ACCEPTED", 15, List.of());
        }

        @Override
        public OutboundOcpiDtos.TokenPushResult pushTokenPut(
                CpoEndpointTarget target,
                TokenDto token,
                String correlationId,
                String traceparent) {
            pushedTokens.add(token);
            return new OutboundOcpiDtos.TokenPushResult(
                    target.partnerId(), token.uid(), "PUT", 1000, "Success");
        }

        @Override
        public OutboundOcpiDtos.TokenPushResult pushTokenPatch(
                CpoEndpointTarget target,
                String countryCode,
                String partyId,
                String tokenUid,
                OutboundOcpiDtos.TokenPatchRequest patch,
                String correlationId,
                String traceparent) {
            patchedTokenUids.add(tokenUid);
            return new OutboundOcpiDtos.TokenPushResult(
                    target.partnerId(), tokenUid, "PATCH", 1000, "Success");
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

    @Autowired
    private ConsentGrantSyncService consentSyncService;

    @Autowired
    private CpoCommandDispatchService commandDispatchService;

    @Autowired
    private CpoTokenPushService tokenPushService;

    @Autowired
    private RecordingCpoOutboundPort outboundStub;

    @Autowired
    private RestClientCpoOutboundAdapter realAdapterBean;

    @BeforeEach
    void setUp() {
        outboundStub.reset();
    }

    @Test
    void wiresRealRestClientResilienceAdapterAndDispatchesCommandsWithCallbackRoundTrip() throws Exception {
        assertThat(realAdapterBean).isNotNull();

        String tenantId = OcpiTestFixtures.uniqueId("tnt-out");
        String partnerId = OcpiTestFixtures.uniqueId("cpo-out");
        String partyId = OcpiTestFixtures.uniquePartyId();
        String tokenC = registerPartner(partnerId, tenantId, "TR", partyId);

        String driverRef = OcpiTestFixtures.uniqueId("drv-out");
        String rfidUid = OcpiTestFixtures.uniqueId("rfid-out");
        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", rfidUid, "RFID", "TREVP00111",
                        "TR-RFID-111", "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-tok",
                TRACEPARENT);

        CpoEndpointTarget target = CpoEndpointTarget.of(
                partnerId, "https://cpo.example/ocpi/2.2.1", "cpo-outbound-tok");

        CpoCommandDispatchService.CommandDispatchResult result = commandDispatchService.dispatchStartSession(
                target, rfidUid, "loc-42", "evse-42", "1", "pay_out_001", "corr-start", TRACEPARENT);

        assertThat(result.command().status()).isEqualTo("ACCEPTED");
        assertThat(outboundStub.startRequests).hasSize(1);
        assertThat(outboundStub.startRequests.getFirst().responseUrl())
                .endsWith("/ocpi/2.2.1/commands/START_SESSION/" + result.command().commandUid());

        // Async CPO callback arrives at the exact response_url path
        String callbackBody = objectMapper.writeValueAsString(Map.of(
                "result", "ACCEPTED",
                "message", List.of(Map.of("language", "en", "text", "Session active"))));
        mockMvc.perform(post("/ocpi/2.2.1/commands/START_SESSION/" + result.command().commandUid())
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(callbackBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        // When circuit breaker is open, STOP_SESSION marks command FAILED and propagates OutboundCpoException
        outboundStub.setFailWithCircuitOpen(true);
        assertThatThrownBy(() -> commandDispatchService.dispatchStopSession(
                target, "ses-55", "pay_out_001", "corr-stop", TRACEPARENT))
                .isInstanceOf(OutboundCpoException.class)
                .satisfies(ex -> assertThat(((OutboundCpoException) ex).isCircuitOpen()).isTrue());

        // Verify initial command still queryable with callback message
        mockMvc.perform(get("/ocpi/2.2.1/commands/" + result.command().commandUid())
                        .header(HttpHeaders.AUTHORIZATION, OcpiTestFixtures.tokenHeader(tokenC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resultMessage").value("Session active"));
    }

    @Test
    void enforcesRcGate001ConsentAndNonPushableEmaidRuleForActiveTokenPushAndRevocation() throws Exception {
        String tenantId = OcpiTestFixtures.uniqueId("tnt-push");
        String partnerId = OcpiTestFixtures.uniqueId("cpo-push");
        String partyId = OcpiTestFixtures.uniquePartyId();
        registerPartner(partnerId, tenantId, "TR", partyId);

        String driverRef = OcpiTestFixtures.uniqueId("drv-push");
        String rfidUid = OcpiTestFixtures.uniqueId("rfid-push");
        String emaidUid = OcpiTestFixtures.uniqueId("emaid-push");
        String contractId = "TREVP" + OcpiTestFixtures.uniquePartyId() + "555";

        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", rfidUid, "RFID", contractId,
                        "TR-RFID-555", "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-rfid",
                TRACEPARENT);
        tokenService.upsertToken(
                tenantId,
                driverRef,
                new TokenDto("TR", "EVP", emaidUid, "EMAID", contractId,
                        null, "EV_PNC", true, "ALLOWED", "tr", Instant.now()),
                "corr-emaid",
                TRACEPARENT);

        CpoEndpointTarget target = CpoEndpointTarget.of(
                partnerId, "https://cpo.example/ocpi/2.2.1", "cpo-outbound-tok");

        // 1. EMAID must never be pushed even before consent evaluation
        CpoTokenPushService.TokenPushOutcome emaidOutcome = tokenPushService.pushTokenToPartner(
                target, emaidUid, "corr-p1", TRACEPARENT);
        assertThat(emaidOutcome.status()).isEqualTo(CpoTokenPushService.PushStatus.SKIPPED_EMAID);
        assertThat(outboundStub.pushedTokens).isEmpty();

        // 2. Without ROAMING_TOKEN_SYNC consent, RFID push is denied fail-closed (RC-GATE-001)
        CpoTokenPushService.TokenPushOutcome deniedOutcome = tokenPushService.pushTokenToPartner(
                target, rfidUid, "corr-p2", TRACEPARENT);
        assertThat(deniedOutcome.status()).isEqualTo(CpoTokenPushService.PushStatus.DENIED_CONSENT);
        assertThat(outboundStub.pushedTokens).isEmpty();

        // 3. Grant active consent -> single push and batch eligible push both deliver only RFID
        consentSyncService.upsertGrant(
                OcpiTestFixtures.uniqueId("grt-push"),
                tenantId,
                driverRef,
                partnerId,
                ConsentPurpose.ROAMING_TOKEN_SYNC,
                "ACTIVE",
                true,
                1L,
                Instant.now().plusSeconds(3600),
                Instant.now());

        CpoTokenPushService.TokenPushOutcome pushedOutcome = tokenPushService.pushTokenToPartner(
                target, rfidUid, "corr-p3", TRACEPARENT);
        assertThat(pushedOutcome.wasPushed()).isTrue();
        assertThat(outboundStub.pushedTokens).hasSize(1);
        assertThat(outboundStub.pushedTokens.getFirst().uid()).isEqualTo(rfidUid);

        outboundStub.reset();
        List<OutboundOcpiDtos.TokenPushResult> batchResults = tokenPushService.pushEligibleTokensForPartner(
                target, "corr-batch", TRACEPARENT);
        assertThat(batchResults).hasSize(1);
        assertThat(batchResults.getFirst().tokenUid()).isEqualTo(rfidUid);

        // 4. RC-GATE-004 revocation push sends PATCH for RFID and skips EMAID
        CpoTokenPushService.TokenPushOutcome revEmaid = tokenPushService.pushTokenRevocation(
                target, emaidUid, "corr-rev-em", TRACEPARENT);
        assertThat(revEmaid.status()).isEqualTo(CpoTokenPushService.PushStatus.SKIPPED_EMAID);

        CpoTokenPushService.TokenPushOutcome revRfid = tokenPushService.pushTokenRevocation(
                target, rfidUid, "corr-rev-rfid", TRACEPARENT);
        assertThat(revRfid.wasPushed()).isTrue();
        assertThat(outboundStub.patchedTokenUids).containsExactly(rfidUid);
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
