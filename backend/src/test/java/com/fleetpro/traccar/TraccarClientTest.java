package com.fleetpro.traccar;

import static com.fleetpro.traccar.TraccarTestData.EMAIL;
import static com.fleetpro.traccar.TraccarTestData.PASSWORD;
import static com.fleetpro.traccar.TraccarTestData.URL;
import static com.fleetpro.traccar.TraccarTestData.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fleetpro.config.TraccarClientConfig;
import com.fleetpro.config.TraccarProperties;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

@ExtendWith(OutputCaptureExtension.class)
class TraccarClientTest {

    private static final String EXPECTED_AUTH = "Basic " + Base64.getEncoder()
            .encodeToString((EMAIL + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));

    private MockRestServiceServer server;
    private TraccarClient client;

    @BeforeEach
    void setUp() {
        TraccarProperties properties = TraccarTestData.configuredProperties();
        RestClient.Builder builder = TraccarClientConfig.configure(RestClient.builder(), properties);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new TraccarClient(builder.build(), properties);
    }

    @Test
    void getDevicesCallsTraccarWithBasicAuthAndParsesResponse() {
        server.expect(requestTo(URL + "/api/devices"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH))
                .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andRespond(withSuccess(json("devices.json"), MediaType.APPLICATION_JSON));

        List<TraccarDevice> devices = client.getDevices();

        server.verify();
        assertThat(devices).hasSize(3);
        TraccarDevice first = devices.getFirst();
        assertThat(first.id()).isEqualTo(1);
        assertThat(first.name()).isEqualTo("TN 01 AB 1234");
        assertThat(first.uniqueId()).isEqualTo("860000000000001");
        assertThat(first.status()).isEqualTo("online");
        assertThat(first.positionId()).isEqualTo(101L);
        assertThat(first.category()).isEqualTo("truck");
        assertThat(first.lastUpdate()).isEqualTo(OffsetDateTime.parse("2026-12-08T09:15:30Z"));
    }

    @Test
    void getLatestPositionsParsesResponse() {
        server.expect(requestTo(URL + "/api/positions"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, EXPECTED_AUTH))
                .andRespond(withSuccess(json("positions.json"), MediaType.APPLICATION_JSON));

        List<TraccarPosition> positions = client.getLatestPositions();

        server.verify();
        assertThat(positions).hasSize(3);
        TraccarPosition p = positions.getFirst();
        assertThat(p.deviceId()).isEqualTo(1);
        assertThat(p.latitude()).isEqualTo(13.0827);
        assertThat(p.longitude()).isEqualTo(80.2707);
        assertThat(p.speed()).isEqualTo(35.1);
        assertThat(p.valid()).isTrue();
        assertThat(p.attributes()).containsEntry("motion", true);
    }

    @Test
    void getDeviceUsesIdQueryParameter() {
        server.expect(requestTo(URL + "/api/devices?id=2"))
                .andRespond(withSuccess("[" + firstObject(json("devices.json"), 1) + "]",
                        MediaType.APPLICATION_JSON));

        assertThat(client.getDevice(2)).get().extracting(TraccarDevice::name).isEqualTo("TN 72 CD 5678");
        server.verify();
    }

    @Test
    void getDeviceReturnsEmptyWhenTraccarReturnsNoMatch() {
        server.expect(requestTo(URL + "/api/devices?id=99"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThat(client.getDevice(99)).isEmpty();
    }

    @Test
    void getPositionUsesIdQueryParameter() {
        server.expect(requestTo(URL + "/api/positions?id=102"))
                .andRespond(withSuccess("[" + firstObject(json("positions.json"), 1) + "]",
                        MediaType.APPLICATION_JSON));

        assertThat(client.getPosition(102)).get().extracting(TraccarPosition::deviceId).isEqualTo(2L);
    }

    @Test
    void emptyBodyIsTreatedAsEmptyList() {
        server.expect(requestTo(URL + "/api/devices")).andRespond(withSuccess());

        assertThat(client.getDevices()).isEmpty();
    }

    @Test
    void unauthorizedMapsToAuthenticationFailed() {
        server.expect(requestTo(URL + "/api/devices")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(client::getDevices).isInstanceOf(TraccarException.AuthenticationFailed.class);
    }

    @Test
    void forbiddenMapsToAuthenticationFailed() {
        server.expect(requestTo(URL + "/api/positions")).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(client::getLatestPositions).isInstanceOf(TraccarException.AuthenticationFailed.class);
    }

    @Test
    void serverErrorMapsToBadResponseWithoutLeakingBody(CapturedOutput output) {
        server.expect(requestTo(URL + "/api/devices"))
                .andRespond(withServerError().body("internal secret stack trace"));

        assertThatThrownBy(client::getDevices)
                .isInstanceOf(TraccarException.BadResponse.class)
                .hasMessageNotContaining("secret")
                .hasNoCause();
        assertThat(output).contains("HTTP 500").doesNotContain("internal secret stack trace");
    }

    @Test
    void malformedJsonMapsToBadResponse() {
        server.expect(requestTo(URL + "/api/devices"))
                .andRespond(withSuccess("{not json", MediaType.APPLICATION_JSON));

        assertThatThrownBy(client::getDevices).isInstanceOf(TraccarException.BadResponse.class);
    }

    @Test
    void socketTimeoutMapsToTimeout() {
        server.expect(requestTo(URL + "/api/devices"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(client::getDevices).isInstanceOf(TraccarException.Timeout.class);
    }

    @Test
    void connectionFailureMapsToUnavailable() {
        server.expect(requestTo(URL + "/api/positions"))
                .andRespond(withException(new ConnectException("Connection refused")));

        assertThatThrownBy(client::getLatestPositions).isInstanceOf(TraccarException.Unavailable.class);
    }

    @Test
    void credentialsNeverAppearInLogsOrExceptionMessages(CapturedOutput output) {
        server.expect(requestTo(URL + "/api/devices")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(client::getDevices)
                .hasMessageNotContaining(PASSWORD)
                .hasMessageNotContaining(EMAIL);
        assertThat(output).doesNotContain(PASSWORD).doesNotContain(EXPECTED_AUTH);
    }

    @Test
    void unconfiguredClientFailsFastWithoutCallingTraccar() {
        TraccarProperties empty = new TraccarProperties(null, null, null, Duration.ofSeconds(1), Duration.ofSeconds(1));
        RestClient.Builder builder = TraccarClientConfig.configure(RestClient.builder(), empty);
        MockRestServiceServer unusedServer = MockRestServiceServer.bindTo(builder).build();
        TraccarClient unconfigured = new TraccarClient(builder.build(), empty);

        assertThat(unconfigured.isConfigured()).isFalse();
        assertThatThrownBy(unconfigured::getDevices).isInstanceOf(TraccarException.NotConfigured.class);
        assertThatThrownBy(unconfigured::getLatestPositions).isInstanceOf(TraccarException.NotConfigured.class);
        unusedServer.verify();
    }

    /** Extracts the n-th top-level object from a JSON array fixture (fixtures are one object per block). */
    private static String firstObject(String jsonArray, int index) {
        String body = jsonArray.trim();
        body = body.substring(1, body.length() - 1);
        int depth = 0;
        int start = -1;
        int found = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '{') {
                if (depth++ == 0) {
                    start = i;
                }
            } else if (c == '}' && --depth == 0) {
                if (found++ == index) {
                    return body.substring(start, i + 1);
                }
            }
        }
        throw new IllegalArgumentException("No object at index " + index);
    }
}
