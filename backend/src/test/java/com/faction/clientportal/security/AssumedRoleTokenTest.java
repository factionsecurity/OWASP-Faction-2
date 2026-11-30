package com.faction.clientportal.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AssumedRoleTokenTest {

    private final JwtTokenProvider provider =
            new JwtTokenProvider("0123456789abcdef0123456789abcdef-test-secret", 3_600_000L);

    @Test void assumedTokenCarriesClaimsAndOnlyGivenAuthorities() {
        String t = provider.generateAssumedToken("admin", List.of("assessments:read:org"),
                new AssumedRole("r1", "o1", "s1"), new Date(System.currentTimeMillis() + 600_000));
        assertThat(provider.getUsername(t)).isEqualTo("admin");
        assertThat(provider.getAuthorities(t)).containsExactly("assessments:read:org");
        assertThat(provider.getAssumedRole(t)).contains(new AssumedRole("r1", "o1", "s1"));
    }

    @Test void assumedTokenNeverOutlivesNotAfter() {
        Date notAfter = new Date(System.currentTimeMillis() + 60_000);
        String t = provider.generateAssumedToken("admin", List.of(), new AssumedRole("r1", null, null), notAfter);
        assertThat(provider.getExpiration(t)).isBeforeOrEqualTo(notAfter);
    }

    @Test void ordinaryTokenHasNoAssumedRole() {
        String t = provider.generateToken("admin", List.of(new SimpleGrantedAuthority("super_admin")));
        assertThat(provider.getAssumedRole(t)).isEmpty();
    }

    @Test void internalAssumptionIsNotExternal() {
        assertThat(new AssumedRole("r1", null, null).external()).isFalse();
        assertThat(new AssumedRole("r1", "o1", null).external()).isTrue();
    }

    @Test void fromReadsOnlyAssumedAuthentication() {
        var plain = new UsernamePasswordAuthenticationToken("a", null, List.of());
        var assumed = new AssumedRoleAuthenticationToken("a", List.of(), new AssumedRole("r1", "o1", null));
        assertThat(AssumedRole.from(plain)).isEmpty();
        assertThat(AssumedRole.from(assumed)).isPresent();
        assertThatThrownBy(() -> AssumedRole.requireNone(assumed)).isInstanceOf(AccessDeniedException.class);
    }
}
