package com.faction.clientportal.service;

import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.service.ApplicationHostLookup.HostSummary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApplicationHostLookupTest {

    private final ApplicationRepository repository = mock(ApplicationRepository.class);
    private final ApplicationHostLookup lookup = new ApplicationHostLookup(repository);

    private static ApplicationRepository.UrlsView view(String id, List<ApplicationUrl> urls) {
        ApplicationRepository.UrlsView view = mock(ApplicationRepository.UrlsView.class);
        when(view.getId()).thenReturn(id);
        when(view.getUrls()).thenReturn(urls);
        return view;
    }

    @Test
    void summarizesPrimaryAndCount() {
        var row = view("a1", List.of(
                new ApplicationUrl("billing01", null, false),
                new ApplicationUrl("a.example.com", "Main", true)));
        when(repository.findUrlsByIdIn(anyCollection())).thenReturn(List.of(row));

        Map<String, HostSummary> result = lookup.forApplications(List.of("a1"));

        assertThat(result).containsOnlyKeys("a1");
        assertThat(result.get("a1")).isEqualTo(new HostSummary("a.example.com", 2));
    }

    @Test
    void legacyListUsesTheFirstEntry() {
        var row = view("a1", List.of(
                new ApplicationUrl("https://one.example.com", null, false),
                new ApplicationUrl("https://two.example.com", null, false)));
        when(repository.findUrlsByIdIn(anyCollection())).thenReturn(List.of(row));

        assertThat(lookup.forApplications(List.of("a1")).get("a1"))
                .isEqualTo(new HostSummary("https://one.example.com", 2));
    }

    @Test
    void applicationsWithoutEntriesAreAbsent() {
        var empty = view("empty", new ArrayList<>());
        var none = view("none", null);
        when(repository.findUrlsByIdIn(anyCollection())).thenReturn(List.of(empty, none));

        assertThat(lookup.forApplications(List.of("empty", "none", "unknown"))).isEmpty();
    }

    @Test
    void oneQueryCoversAllIdsIgnoringNullsAndDuplicates() {
        when(repository.findUrlsByIdIn(anyCollection())).thenReturn(List.of());

        lookup.forApplications(Arrays.asList("a1", null, "a2", "a1"));

        verify(repository, times(1)).findUrlsByIdIn(Set.of("a1", "a2"));
    }

    @Test
    void emptyInputMakesNoQuery() {
        assertThat(lookup.forApplications(List.of())).isEmpty();
        assertThat(lookup.forApplications(Arrays.asList(null, null))).isEmpty();
        assertThat(lookup.forApplications(null)).isEmpty();

        verifyNoInteractions(repository);
    }
}
