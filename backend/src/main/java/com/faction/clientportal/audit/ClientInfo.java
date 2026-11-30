package com.faction.clientportal.audit;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where a request came from, as recorded in the logs.
 *
 * <p>The address is the socket peer ({@code getRemoteAddr()}). {@code X-Forwarded-For} is
 * deliberately not read: the application does not configure {@code server.forward-headers-strategy}
 * or any other trusted-proxy handling, so the header is client-supplied and anyone could write any
 * address into the log with it. If the app is later put behind a proxy and configured to trust it,
 * the container rewrites {@code getRemoteAddr()} and this picks that up with no change.
 */
public record ClientInfo(String ipAddress, String userAgent) {

    static final int MAX_USER_AGENT = 512;
    static final int MAX_IP = 64;

    public static ClientInfo from(HttpServletRequest request) {
        if (request == null) {
            return new ClientInfo(null, null);
        }
        return new ClientInfo(truncate(request.getRemoteAddr(), MAX_IP),
                truncate(request.getHeader("User-Agent"), MAX_USER_AGENT));
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
