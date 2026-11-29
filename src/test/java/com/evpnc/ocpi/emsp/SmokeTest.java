package com.evpnc.ocpi.emsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * End-to-end smoke test booting the OCPI eMSP server on a real port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SmokeTest {

    @LocalServerPort
    private int port;

    @Test
    void healthEndpointReportsUpAndOcpiRequiresAuth() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest healthReq = HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/actuator/health"))
                    .GET()
                    .build();
            HttpResponse<String> healthResp = client.send(healthReq, HttpResponse.BodyHandlers.ofString());
            assertThat(healthResp.statusCode()).isEqualTo(200);
            assertThat(healthResp.body()).contains("\"status\":\"UP\"");

            HttpRequest ocpiReq = HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/ocpi/versions"))
                    .GET()
                    .build();
            HttpResponse<String> ocpiResp = client.send(ocpiReq, HttpResponse.BodyHandlers.ofString());
            assertThat(ocpiResp.statusCode()).isEqualTo(401);
            assertThat(ocpiResp.body()).contains("\"status_code\":4001");
            assertThat(ocpiResp.body()).doesNotContain("Exception", "java.lang", "\tat ");
        }
    }
}
