package com.faction.clientportal.service;

import com.faction.clientportal.model.ApplicationUrl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for an application's address list: what an entry may be and which one is primary. */
public final class ApplicationUrls {

    private static final int MAX_LENGTH = 2048;
    // Same patterns as URL_PATTERN and HOST_PATTERN in frontend/src/utils/applicationUrls.ts; keep the two in step.
    private static final Pattern URL_PATTERN = Pattern.compile(
            "^https?://[^\\x00-\\x20\\x7F-\\x9F\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF<>\"/?#]+"
                    + "(?:[/?#][^\\x00-\\x20\\x7F-\\x9F\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF<>\"]*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_PATTERN = Pattern.compile("^[._-]*[A-Za-z0-9][A-Za-z0-9._-]*(:[0-9]{1,5})?$");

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
        if (isUrl(value) || HOST_PATTERN.matcher(value).matches()) {
            return null;
        }
        return "must be an http(s) URL or a host name";
    }

    /**
     * True when the address has the URL form: {@code http://} or {@code https://}, a non-empty
     * authority, then an optional remainder, with no whitespace, control characters, {@code <},
     * {@code >} or {@code "} anywhere. Only such an address is ever rendered as a link.
     */
    public static boolean isUrl(String address) {
        return address != null && URL_PATTERN.matcher(address.trim()).matches();
    }

    /**
     * Cleans the incoming entries and picks exactly one primary. When any flag was sent the first
     * flagged entry wins; otherwise the stored primary stays primary if its address is still there;
     * otherwise the first entry is primary.
     *
     * <p>An entry whose address is exactly one already stored (after trimming) is kept as it is,
     * without validation, so an entry saved under an older rule never blocks a save. Each stored
     * entry covers one incoming entry: a duplicate address (ignoring case) is rejected unless every
     * copy of it is one that was already stored.
     *
     * @throws IllegalArgumentException for an invalid or duplicate new address
     */
    public static List<ApplicationUrl> normalize(List<ApplicationUrl> incoming, boolean anyFlagSent,
                                          List<ApplicationUrl> stored) {
        List<ApplicationUrl> result = new ArrayList<>();
        if (incoming == null || incoming.isEmpty()) {
            return result;
        }
        Map<String, Integer> unclaimedStored = new HashMap<>();
        if (stored != null) {
            for (ApplicationUrl entry : stored) {
                String address = entry == null || entry.getUrl() == null ? "" : entry.getUrl().trim();
                if (!address.isEmpty()) {
                    unclaimedStored.merge(address, 1, Integer::sum);
                }
            }
        }
        Set<String> seen = new HashSet<>();
        Set<String> seenNew = new HashSet<>();
        int flagged = -1;
        for (int i = 0; i < incoming.size(); i++) {
            ApplicationUrl entry = incoming.get(i);
            String address = entry.getUrl() == null ? "" : entry.getUrl().trim();
            boolean alreadyStored = unclaimedStored.getOrDefault(address, 0) > 0;
            if (alreadyStored) {
                unclaimedStored.merge(address, -1, Integer::sum);
            } else {
                String problem = problem(address);
                if (problem != null) {
                    throw new IllegalArgumentException("Address " + (i + 1) + " ('" + address + "'): " + problem);
                }
            }
            String key = address.toLowerCase(Locale.ROOT);
            boolean duplicate = !seen.add(key);
            // A pair of copies is allowed only when both were already stored: a new copy, or a
            // stored one after a new copy, is rejected.
            if (duplicate && (!alreadyStored || seenNew.contains(key))) {
                throw new IllegalArgumentException("Address '" + address + "' is listed more than once");
            }
            if (!alreadyStored) {
                seenNew.add(key);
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
