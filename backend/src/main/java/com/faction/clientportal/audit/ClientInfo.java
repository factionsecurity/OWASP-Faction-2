package com.faction.clientportal.audit;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Where a request came from, as recorded in the logs.
 *
 * <p>The app normally runs behind at least one proxy, where the socket peer is only ever the proxy,
 * and which header carries the visitor's address depends on the proxy. So the headers to read are
 * configuration ({@code faction.security.client-ip-headers}, env {@code CLIENT_IP_HEADERS}; see
 * {@link ClientIpHeaders}): the address is the first of those headers that holds an IP address
 * (for a list such as {@code X-Forwarded-For}, its first entry), and the socket peer
 * ({@code getRemoteAddr()}) when none does or none is configured.
 *
 * <p>A header is trustworthy only when the proxy in front of the app sets it and the app cannot be
 * reached around that proxy; naming a header nothing overwrites lets a client choose the address
 * written here. A value that is not an IP address is ignored, so a header cannot put free text in
 * the log.
 */
public record ClientInfo(String ipAddress, String userAgent) {

    static final int MAX_USER_AGENT = 512;
    static final int MAX_IP = 64;

    public static ClientInfo from(HttpServletRequest request) {
        return from(request, ClientIpHeaders.current());
    }

    static ClientInfo from(HttpServletRequest request, List<String> headers) {
        if (request == null) {
            return new ClientInfo(null, null);
        }
        String address = null;
        for (String header : headers) {
            address = firstAddress(request.getHeader(header));
            if (address != null) {
                break;
            }
        }
        return new ClientInfo(truncate(address != null ? address : request.getRemoteAddr(), MAX_IP),
                truncate(request.getHeader("User-Agent"), MAX_USER_AGENT));
    }

    /** The first entry of a header value if it looks like an IPv4 or IPv6 address, else null. */
    static String firstAddress(String header) {
        if (header == null) {
            return null;
        }
        int comma = header.indexOf(',');
        String first = (comma < 0 ? header : header.substring(0, comma)).trim();
        if (first.isEmpty() || first.length() > MAX_IP || !first.matches("[0-9A-Fa-f:.]+")
                || !(first.contains(".") || first.contains(":"))) {
            return null;
        }
        return first;
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
