package com.faction.clientportal.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Plain unit test (no Spring context): the guard reads only the environment. */
class ManagementPortGuardTest {

    private static MockEnvironment env(String serverPort, String managementPort, String exposure) {
        MockEnvironment env = new MockEnvironment();
        if (serverPort != null) env.setProperty("server.port", serverPort);
        if (managementPort != null) env.setProperty("management.server.port", managementPort);
        if (exposure != null) env.setProperty("management.endpoints.web.exposure.include", exposure);
        return env;
    }

    @Test
    void managementPortEqualsServerPort_WithPrometheusExposed_FailsStartup() {
        assertThatThrownBy(() -> ManagementPortGuard.check(env("8080", "8080", "health,info,prometheus")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FACTION_MANAGEMENT_PORT")
                .hasMessageContaining("server.port=8080")
                .hasMessageContaining("public");
        // a wildcard exposure includes prometheus too
        assertThatThrownBy(() -> ManagementPortGuard.check(env("9000", "9000", "*")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void managementPortUnset_WithPrometheusExposed_FailsStartup() {
        assertThatThrownBy(() -> ManagementPortGuard.check(env("8080", null, "health,prometheus")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unset");
        assertThatThrownBy(() -> ManagementPortGuard.check(env("8080", " ", "health,prometheus")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void separatePorts_RandomPorts_DisabledActuator_OrNoPrometheus_Start() {
        assertThatCode(() -> ManagementPortGuard.check(env("8080", "8081", "health,info,prometheus")))
                .doesNotThrowAnyException();
        assertThatCode(() -> ManagementPortGuard.check(env(null, "8081", "health,info,prometheus")))
                .doesNotThrowAnyException();
        assertThatCode(() -> ManagementPortGuard.check(env("0", "0", "health,info,prometheus")))
                .doesNotThrowAnyException();
        assertThatCode(() -> ManagementPortGuard.check(env("8080", "-1", "health,info,prometheus")))
                .doesNotThrowAnyException();
        assertThatCode(() -> ManagementPortGuard.check(env("8080", "8080", "health,info")))
                .doesNotThrowAnyException();
    }
}
