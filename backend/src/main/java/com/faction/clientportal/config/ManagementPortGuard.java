package com.faction.clientportal.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Refuses to start when the metrics endpoint would land on the application port.
 *
 * <p>{@code /actuator/prometheus} is unauthenticated, which is safe only because it lives on the management port
 * ({@code FACTION_MANAGEMENT_PORT}, default 8081) that nginx never proxies. Spring serves actuator on the
 * application port when the management port is unset or equal to {@code server.port}, and the permitAll then makes
 * the metrics public through nginx. Rather than start like that, fail with a message that says what to change.
 */
@Component
public class ManagementPortGuard {

    public ManagementPortGuard(Environment environment) {
        check(environment);
    }

    static void check(Environment env) {
        if (!prometheusExposed(env)) {
            return;
        }
        String serverPort = env.getProperty("server.port", "8080").trim();
        String managementPort = env.getProperty("management.server.port", "").trim();
        if ("-1".equals(managementPort)) {
            return; // actuator over HTTP is off altogether
        }
        // 0 is a random port, as in tests: it never equals the application port
        if (managementPort.isEmpty() || (!"0".equals(managementPort) && managementPort.equals(serverPort))) {
            throw new IllegalStateException("FACTION_MANAGEMENT_PORT (management.server.port="
                    + (managementPort.isEmpty() ? "unset" : managementPort) + ") must be set and differ from the "
                    + "application port (server.port=" + serverPort + "): /actuator/prometheus is served without "
                    + "authentication and would be public on the application port. Pick a free port that nginx does "
                    + "not proxy, e.g. FACTION_MANAGEMENT_PORT=8081.");
        }
    }

    private static boolean prometheusExposed(Environment env) {
        String include = env.getProperty("management.endpoints.web.exposure.include", "");
        return Arrays.stream(include.split(","))
                .map(String::trim)
                .anyMatch(e -> e.equals("prometheus") || e.equals("*"));
    }
}
