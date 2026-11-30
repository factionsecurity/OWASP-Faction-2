package com.faction.clientportal.config;

import com.faction.clientportal.security.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Actuator runs on its own management port (which nginx never proxies). Metrics are scrapeable there without
 * credentials and do not exist on the application port, while health stays on the application port for the
 * container healthchecks.
 *
 * <p>This is a real-server context of its own, an extra connection pool on top of the cached mock-server ones,
 * which tipped the test database over its client limit. It keeps that pool to two connections rather than closing
 * the context after the class: under the test profile's {@code create-drop}, closing a context drops every table
 * in the database the cached contexts still share, and each test class that runs afterwards fails.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ManagementPortTest extends TestContainersConfig {

    @DynamicPropertySource
    static void smallPool(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "2");
    }

    @LocalServerPort int port;
    @LocalManagementPort int managementPort;
    @Autowired JwtTokenProvider jwt;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(int p, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + p + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void prometheus_IsServedUnauthenticatedOnManagementPortOnly() throws Exception {
        assertThat(managementPort).isNotEqualTo(port);

        HttpResponse<String> scrape = get(managementPort, "/actuator/prometheus");
        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.body()).contains("jvm_memory_used_bytes");

        // On the application port: refused to anonymous callers like any other path, and absent even for an
        // authenticated super admin. (An unmapped path answers 500 there today, not 404, because
        // GlobalExceptionHandler's catch-all also catches NoResourceFoundException; either way, no metrics.)
        assertThat(get(port, "/actuator/prometheus").statusCode()).isEqualTo(403);
        String token = jwt.generateToken("metrics-probe", List.of(new SimpleGrantedAuthority("super_admin")));
        HttpResponse<String> asAdmin = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/actuator/prometheus"))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(asAdmin.statusCode()).isNotEqualTo(200);
        assertThat(asAdmin.body()).doesNotContain("jvm_memory_used_bytes");
    }

    @Test
    void healthAndInfo_StillAnswerOnApplicationPort() throws Exception {
        HttpResponse<String> health = get(port, "/actuator/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/info").statusCode()).isEqualTo(200);

        assertThat(get(managementPort, "/actuator/health").statusCode()).isEqualTo(200);
    }

    @Test
    void otherActuatorEndpoints_AreNotExposed() throws Exception {
        assertThat(get(managementPort, "/actuator/env").statusCode()).isNotEqualTo(200);
        assertThat(get(port, "/actuator/env").statusCode()).isNotEqualTo(200);
    }
}
