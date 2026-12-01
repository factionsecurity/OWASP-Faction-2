package com.faction.clientportal.service;

import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.repository.ApplicationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Primary host and entry count of applications, for table rows that name an application.
 *
 * <p>Every caller hands over the ids of a whole page (or list) at once: the lookup is a single
 * query for all of them, never one per row. Callers that already hold the loaded applications
 * should use {@link #summarize(List)} on those and make no query at all.
 */
@Service
@RequiredArgsConstructor
public class ApplicationHostLookup {

    /** The application's primary entry and how many entries it has. */
    public record HostSummary(String primary, int count) {
    }

    private final ApplicationRepository applicationRepository;

    /**
     * Summaries for the given applications, by application id. Nulls and duplicates in the input
     * are ignored, empty input makes no query, and applications without entries are absent. Never
     * look up a null key in the result: an immutable map rejects it.
     */
    public Map<String, HostSummary> forApplications(Collection<String> applicationIds) {
        if (applicationIds == null) {
            return Map.of();
        }
        Set<String> ids = applicationIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, HostSummary> result = new HashMap<>();
        for (ApplicationRepository.UrlsView row : applicationRepository.findUrlsByIdIn(ids)) {
            HostSummary summary = summarize(row.getUrls());
            if (summary != null) {
                result.put(row.getId(), summary);
            }
        }
        return result;
    }

    /** The summary of one address list; null when there are no entries. */
    public static HostSummary summarize(List<ApplicationUrl> urls) {
        ApplicationUrl primary = ApplicationUrls.primaryOf(urls);
        if (primary == null) {
            return null;
        }
        return new HostSummary(primary.getUrl(), urls.size());
    }
}
