package com.faction.clientportal.controller;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.actuate.autoconfigure.web.server.ConditionalOnManagementPort;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.actuate.info.InfoEndpoint;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Keeps {@code /actuator/health} and {@code /actuator/info} answering on {@code server.port} once actuator moves to
 * its own management port: the Dockerfile and compose healthchecks probe {@code localhost:8080/actuator/health}.
 * Nothing else from actuator (notably {@code /actuator/prometheus}) is served here. Only active while the
 * management port differs from the server port; otherwise actuator serves these paths itself.
 */
@Hidden // infrastructure probes, not part of the API
@RestController
@ConditionalOnManagementPort(ManagementPortType.DIFFERENT)
public class MainPortHealthController {

    private final HealthEndpoint health;
    private final InfoEndpoint info;

    public MainPortHealthController(HealthEndpoint health, InfoEndpoint info) {
        this.health = health;
        this.info = info;
    }

    @GetMapping("/actuator/health")
    public ResponseEntity<HealthComponent> health() {
        HealthComponent h = health.health();
        HttpStatus status = Status.DOWN.equals(h.getStatus()) || Status.OUT_OF_SERVICE.equals(h.getStatus())
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;
        return ResponseEntity.status(status).body(h);
    }

    @GetMapping("/actuator/info")
    public Map<String, Object> info() {
        return info.info();
    }
}
