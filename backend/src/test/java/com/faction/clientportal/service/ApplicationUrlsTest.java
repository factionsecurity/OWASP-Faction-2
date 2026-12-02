package com.faction.clientportal.service;

import com.faction.clientportal.model.ApplicationUrl;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationUrlsTest {

    private static ApplicationUrl entry(String url, boolean primary) {
        return new ApplicationUrl(url, "t", primary);
    }

    private static String primaryAddress(List<ApplicationUrl> list) {
        List<ApplicationUrl> flagged = list.stream().filter(ApplicationUrl::isPrimary).toList();
        assertThat(flagged).hasSize(1);
        return flagged.get(0).getUrl();
    }

    @Test
    void acceptsUrlsAndHosts() {
        for (String ok : List.of("https://a.example.com/x", "http://h", "billing01", "db.corp.example.com",
                "10.20.30.40", "app-01:8443", "my_host", "HTTPS://A.EXAMPLE.COM",
                "http://my_host/", "https://app_1.internal.example.com/", "https://example.com/?q={x}",
                "https://example.com/a|b", "https://example.com/a^b", "https://example.com/#a#b",
                "http://h/%zz", "https://b\u00fccher.example/", "http://host:99999/")) {
            assertThat(ApplicationUrls.problem(ok)).as(ok).isNull();
        }
    }

    @Test
    void rejectsEverythingElse() {
        for (String bad : List.of("", "  ", "ftp://x", "javascript:alert(1)", "has space", "host:port",
                "https://", "a".repeat(2049), "https://example.com/a b", "https:///x", "https://exa mple.com",
                "https://example.com/<x>", "https://example.com/a\"b", "https://example.com/>",
                "https://example.com/a\tb", "https://example.com/a\u0000b", "...", "-", "_", ".:80")) {
            assertThat(ApplicationUrls.problem(bad)).as(bad).isNotNull();
        }
    }

    @Test
    void noFlagsAndNothingStored_FirstIsPrimary() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a.example.com", false), entry("b.example.com", false)), false, List.of());
        assertThat(primaryAddress(out)).isEqualTo("a.example.com");
    }

    @Test
    void severalFlagged_FirstFlaggedWins() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a", false), entry("b", true), entry("c", true)), true, List.of());
        assertThat(primaryAddress(out)).isEqualTo("b");
    }

    @Test
    void flagsSentButNoneTrue_FirstIsPrimary() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a", false), entry("b", false)), true, List.of(entry("b", true)));
        assertThat(primaryAddress(out)).isEqualTo("a");
    }

    @Test
    void noFlagsSent_KeepsStoredPrimaryByAddressIgnoringCase() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a.example.com", false), entry("billing01", false)), false,
                List.of(entry("x", false), entry("Billing01", true)));
        assertThat(primaryAddress(out)).isEqualTo("billing01");
    }

    @Test
    void noFlagsSent_StoredPrimaryGone_FirstIsPrimary() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a", false), entry("b", false)), false, List.of(entry("gone", true)));
        assertThat(primaryAddress(out)).isEqualTo("a");
    }

    @Test
    void duplicateAddressIgnoringCase_IsRejected() {
        assertThatThrownBy(() -> ApplicationUrls.normalize(
                List.of(entry("Billing01", false), entry("billing01", false)), false, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("billing01");
    }

    @Test
    void isUrl_IsTheUrlFormOnly() {
        assertThat(ApplicationUrls.isUrl("https://example.com/?q={x}")).isTrue();
        assertThat(ApplicationUrls.isUrl("http://my_host/")).isTrue();
        assertThat(ApplicationUrls.isUrl("billing01")).isFalse();
        assertThat(ApplicationUrls.isUrl("ftp://x")).isFalse();
        assertThat(ApplicationUrls.isUrl("javascript:alert(1)")).isFalse();
        assertThat(ApplicationUrls.isUrl("https://example.com/<x>")).isFalse();
        assertThat(ApplicationUrls.isUrl(null)).isFalse();
    }

    @Test
    void storedEntryTheRuleRejects_IsKeptUnchanged() {
        List<ApplicationUrl> stored = List.of(entry("ftp://x", true), entry("billing01", false));
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(new ApplicationUrl(" ftp://x ", "t", false), entry("billing01", false)), false, stored);
        assertThat(out).extracting(ApplicationUrl::getUrl).containsExactly("ftp://x", "billing01");
        assertThat(primaryAddress(out)).isEqualTo("ftp://x");
    }

    @Test
    void newEntryTheRuleRejects_FailsAlongsideAStoredOne() {
        List<ApplicationUrl> stored = List.of(entry("ftp://x", true));
        assertThatThrownBy(() -> ApplicationUrls.normalize(
                List.of(entry("ftp://x", false), entry("ftp://y", false)), false, stored))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ftp://y");
    }

    @Test
    void storedEntryMatchesOnlyTheExactAddress() {
        List<ApplicationUrl> stored = List.of(entry("ftp://x", true));
        assertThatThrownBy(() -> ApplicationUrls.normalize(List.of(entry("FTP://x", false)), false, stored))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void storedDuplicatesResubmittedUnchanged_Pass() {
        List<ApplicationUrl> stored = List.of(entry("a", true), entry("A", false));
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(entry("a", false), entry("A", false)), false, stored);
        assertThat(out).extracting(ApplicationUrl::getUrl).containsExactly("a", "A");
        assertThat(primaryAddress(out)).isEqualTo("a");
    }

    @Test
    void addingAThirdCopyOfAStoredDuplicate_Fails() {
        List<ApplicationUrl> stored = List.of(entry("a", true), entry("A", false));
        assertThatThrownBy(() -> ApplicationUrls.normalize(
                List.of(entry("a", false), entry("A", false), entry("a", false)), false, stored))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than once");
    }

    @Test
    void newDuplicateOfAStoredAddress_Fails() {
        List<ApplicationUrl> stored = List.of(entry("billing01", true));
        assertThatThrownBy(() -> ApplicationUrls.normalize(
                List.of(entry("billing01", false), entry("BILLING01", false)), false, stored))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than once");
    }

    @Test
    void blankTitleBecomesNull() {
        List<ApplicationUrl> out = ApplicationUrls.normalize(
                List.of(new ApplicationUrl("  host1  ", "   ", false)), false, List.of());
        assertThat(out.get(0).getTitle()).isNull();
        assertThat(out.get(0).getUrl()).isEqualTo("host1");
    }

    @Test
    void primaryOf_LegacyListWithoutFlags_IsTheFirstEntry() {
        List<ApplicationUrl> legacy = List.of(new ApplicationUrl("a", "A"), new ApplicationUrl("b", "B"));
        assertThat(ApplicationUrls.primaryOf(legacy).getUrl()).isEqualTo("a");
    }

    @Test
    void primaryOf_EmptyOrNull_IsNull() {
        assertThat(ApplicationUrls.primaryOf(null)).isNull();
        assertThat(ApplicationUrls.primaryOf(List.of())).isNull();
    }

    @Test
    void storedJsonWithoutTheKeyReadsAsNotPrimary_AndOnlyStoredPropertiesAreSerialized() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        ApplicationUrl legacy = mapper.readValue("{\"url\":\"a\",\"title\":\"A\"}", ApplicationUrl.class);
        assertThat(legacy.isPrimary()).isFalse();
        var entry = mapper.readTree(mapper.writeValueAsString(new ApplicationUrl("a", "A", true)));
        assertThat(entry.fieldNames()).toIterable().containsExactlyInAnyOrder("url", "title", "primary");
    }

    @Test
    void aLongAddressThatFailsLateIsRejectedQuickly() {
        String address = "http://" + "!".repeat(200_000) + "<";
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                () -> assertThat(ApplicationUrls.isUrl(address)).isFalse());
    }
}
