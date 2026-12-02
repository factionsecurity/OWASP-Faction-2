package com.faction.clientportal.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * The request headers the logs read a visitor's address from, in order of preference.
 *
 * <p>Set with {@code CLIENT_IP_HEADERS}, a comma-separated list. The default, {@code X-Real-IP},
 * is what the bundled nginx sets to the address that connected to it, overwriting anything the
 * visitor sent. Behind a further proxy that address is the proxy's, and the header that proxy sets
 * goes first instead: {@code CF-Connecting-IP} for Cloudflare, {@code X-Forwarded-For} for most
 * load balancers. An empty value reads no header at all.
 *
 * <p>Held statically because {@link ClientInfo#from} is called from places with no bean to hand.
 */
@Component
public class ClientIpHeaders {

    static final List<String> DEFAULT = List.of("X-Real-IP");

    private static volatile List<String> current = DEFAULT;

    public ClientIpHeaders(@Value("${faction.security.client-ip-headers:X-Real-IP}") String configured) {
        current = parse(configured);
    }

    static List<String> current() {
        return current;
    }

    static List<String> parse(String configured) {
        if (configured == null) {
            return List.of();
        }
        return Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty() && name.matches("[A-Za-z0-9-]+"))
                .toList();
    }
}
