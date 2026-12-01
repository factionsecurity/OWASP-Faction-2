package com.faction.clientportal.service;

import com.faction.clientportal.model.ApplicationUrl;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for an application's address list: what an entry may be and which one is primary. */
public final class ApplicationUrls {

    private static final int MAX_LENGTH = 2048;
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._-]+(:\\d{1,5})?");

    private ApplicationUrls() {
    }

    /** Null when the address is acceptable, otherwise a message saying why not. */
    public static String problem(String address) {
        String value = address == null ? "" : address.trim();
        if (value.isEmpty()) {
            return "address is required";
        }
        if (value.length() > MAX_LENGTH) {
            return "address is longer than " + MAX_LENGTH + " characters";
        }
        if (isUrl(value) || HOST.matcher(value).matches()) {
            return null;
        }
        return "must be an http(s) URL or a host name";
    }

    /** True for an absolute http or https URL with a host. */
    public static boolean isUrl(String address) {
        if (address == null) {
            return false;
        }
        try {
            URI uri = new URI(address.trim());
            String scheme = uri.getScheme();
            return scheme != null
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Cleans the incoming entries and picks exactly one primary. When any flag was sent the first
     * flagged entry wins; otherwise the stored primary stays primary if its address is still there;
     * otherwise the first entry is primary.
     *
     * @throws IllegalArgumentException for an invalid or duplicate address
     */
    public static List<ApplicationUrl> normalize(List<ApplicationUrl> incoming, boolean anyFlagSent,
                                          List<ApplicationUrl> stored) {
        List<ApplicationUrl> result = new ArrayList<>();
        if (incoming == null || incoming.isEmpty()) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        int flagged = -1;
        for (int i = 0; i < incoming.size(); i++) {
            ApplicationUrl entry = incoming.get(i);
            String address = entry.getUrl() == null ? "" : entry.getUrl().trim();
            String problem = problem(address);
            if (problem != null) {
                throw new IllegalArgumentException("Address " + (i + 1) + " ('" + address + "'): " + problem);
            }
            if (!seen.add(address.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Address '" + address + "' is listed more than once");
            }
            String title = entry.getTitle() == null || entry.getTitle().isBlank() ? null : entry.getTitle().trim();
            if (flagged < 0 && entry.isPrimary()) {
                flagged = i;
            }
            result.add(new ApplicationUrl(address, title, false));
        }
        int primary = 0;
        if (anyFlagSent) {
            primary = Math.max(flagged, 0);
        } else {
            ApplicationUrl storedPrimary = primaryOf(stored);
            if (storedPrimary != null && storedPrimary.getUrl() != null) {
                for (int i = 0; i < result.size(); i++) {
                    if (result.get(i).getUrl().equalsIgnoreCase(storedPrimary.getUrl().trim())) {
                        primary = i;
                        break;
                    }
                }
            }
        }
        result.get(primary).setPrimary(true);
        return result;
    }

    /** The flagged entry, else the first, else null. */
    public static ApplicationUrl primaryOf(List<ApplicationUrl> urls) {
        if (urls == null || urls.isEmpty()) {
            return null;
        }
        return urls.stream().filter(ApplicationUrl::isPrimary).findFirst().orElse(urls.get(0));
    }
}
