package com.faction.clientportal.service.ai;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an AI provider's base URL may be. The server calls this URL itself, so it is limited to a plain
 * http(s) address: no credentials, query or fragment, and never a link-local or cloud metadata address.
 * Private and loopback hosts stay allowed, since self-hosted models live there.
 */
public final class AiBaseUrl {

    /** scheme://host[:port][/path], where host is a name, an IPv4 address or a bracketed IPv6 address. */
    public static final String PATTERN =
            "^https?://([A-Za-z0-9._-]+|\\[[0-9A-Fa-f:.]+\\])(:[0-9]{1,5})?(/[A-Za-z0-9._~%/-]*)?$";

    private static final Pattern COMPILED = Pattern.compile(PATTERN);

    private AiBaseUrl() {}

    /** Null when the URL is acceptable, otherwise the reason to show the administrator. */
    public static String problem(String baseUrl) {
        Matcher m = baseUrl == null ? null : COMPILED.matcher(baseUrl);
        if (m == null || !m.matches()) {
            return "Base URL must be an http or https address with no credentials, query or fragment.";
        }
        // from the pattern, not java.net.URI: URI reports no host for names with an underscore (container names)
        String host = m.group(1);
        if (isMetadataOrLinkLocal(host.toLowerCase(Locale.ROOT))) {
            return "Base URL points at a link-local or cloud metadata address, which is not allowed.";
        }
        return null;
    }

    private static boolean isMetadataOrLinkLocal(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.startsWith("169.254.")
                || h.equals("metadata.google.internal")
                || h.equals("metadata")
                || h.startsWith("fe80:")
                || h.equals("fd00:ec2::254")
                || h.startsWith("::ffff:169.254.");
    }
}
