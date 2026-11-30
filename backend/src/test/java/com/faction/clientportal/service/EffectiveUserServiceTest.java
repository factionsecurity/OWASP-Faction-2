package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.RecentAssumption;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.security.AssumedRole;
import com.faction.clientportal.security.AssumedRoleAuthenticationToken;
import com.faction.clientportal.security.RequiresPermissionAuthorizationManager;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The effective caller: a super admin viewing the app as a client role is treated as an external
 * member of the chosen organization (or sub-organization), without their own row changing.
 */
@SpringBootTest
@ActiveProfiles("test")
class EffectiveUserServiceTest extends TestContainersConfig {

    @Autowired private EffectiveUserService effectiveUserService;
    @Autowired private AccessScopeService accessScopeService;
    @Autowired private UserRepository userRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private SubOrganizationRepository subOrganizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transactionTemplate;

    private String orgA;
    private String orgB;
    private String subA1;
    private Application appA;
    private Application appA1;
    private Application appB;
    private User admin;

    @BeforeEach
    void setUp() {
        applicationRepository.deleteAll();
        subOrganizationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();

        orgA = organizationRepository.save(Organization.builder().name("A").description("d").build()).getId();
        orgB = organizationRepository.save(Organization.builder().name("B").description("d").build()).getId();
        subA1 = subOrganizationRepository.save(SubOrganization.builder()
                .organizationId(orgA).name("A1").createdAt(LocalDateTime.now()).build()).getId();

        appA = applicationRepository.save(Application.builder().name("appA").organizationId(orgA).build());
        appA1 = applicationRepository.save(Application.builder().name("appA1")
                .organizationId(orgA).subOrganizationId(subA1).build());
        appB = applicationRepository.save(Application.builder().name("appB").organizationId(orgB).build());

        admin = userRepository.save(User.builder()
                .username("admin")
                .password("x")
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build());
    }

    @Test
    void noAssumptionReturnsRealUser() {
        User resolved = effectiveUserService.resolve(plainAuth()).orElseThrow();

        assertThat(resolved.getId()).isEqualTo(admin.getId());
        assertThat(resolved.getIsInternal()).isTrue();
        assertThat(resolved.getOrganizationIds()).isEmpty();
    }

    @Test
    void internalAssumptionReturnsRealUser() {
        Authentication auth = new AssumedRoleAuthenticationToken("admin",
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_ALL.getPermission())),
                new AssumedRole("internal-role", null, null));

        User resolved = effectiveUserService.resolve(auth).orElseThrow();

        assertThat(resolved.getIsInternal()).isTrue();
        assertThat(resolved.getOrganizationIds()).isEmpty();
        assertThat(resolved.getSubOrganizationIds()).isEmpty();
    }

    @Test
    void usernameLookupFollowsTheCurrentRequest() {
        userRepository.save(User.builder().username("someone").password("x")
                .loginOption(LoginOption.NATIVE).isInternal(true).createdAt(LocalDateTime.now()).build());
        SecurityContextHolder.getContext().setAuthentication(assumedAuth(orgA, null));
        try {
            // The request's own user is seen through the assumption...
            assertThat(effectiveUserService.resolve("admin").orElseThrow().getIsInternal()).isFalse();
            // ...anybody else is just their row.
            assertThat(effectiveUserService.resolve("someone").orElseThrow().getIsInternal()).isTrue();
        } finally {
            SecurityContextHolder.clearContext();
        }
        // No request at all (a scheduler, async work): the plain row.
        assertThat(effectiveUserService.resolve("admin").orElseThrow().getIsInternal()).isTrue();
    }

    @Test
    void externalAssumptionOverlaysOrganization() {
        User resolved = effectiveUserService.resolve(assumedAuth(orgA, null)).orElseThrow();

        assertThat(resolved.getId()).isEqualTo(admin.getId());
        assertThat(resolved.getUsername()).isEqualTo("admin");
        assertThat(resolved.getIsInternal()).isFalse();
        assertThat(resolved.getOrganizationIds()).containsExactly(orgA);
        assertThat(resolved.getSubOrganizationIds()).isEmpty();
    }

    @Test
    void externalAssumptionDropsTheAdminsTeamsAndRoles() {
        User row = userRepository.findById(admin.getId()).orElseThrow();
        row.setTeamIds(new java.util.ArrayList<>(List.of("red-team")));
        row.setRoleIds(new java.util.ArrayList<>(List.of("super-admin-role")));
        userRepository.save(row);

        User external = effectiveUserService.resolve(assumedAuth(orgA, null)).orElseThrow();
        assertThat(external.getTeamIds()).isEmpty();
        assertThat(external.getRoleIds()).isEmpty();
        assertThat(external.isAssumedExternalView()).isTrue();

        // An internal assumption keeps the admin's own teams by design.
        Authentication internal = new AssumedRoleAuthenticationToken("admin",
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_TEAM.getPermission())),
                new AssumedRole("internal-role", null, null));
        assertThat(effectiveUserService.resolve(internal).orElseThrow().getTeamIds()).containsExactly("red-team");
    }

    @Test
    void subOrganizationReplacesOrganization() {
        User resolved = effectiveUserService.resolve(assumedAuth(orgA, subA1)).orElseThrow();

        assertThat(resolved.getIsInternal()).isFalse();
        assertThat(resolved.getOrganizationIds()).isEmpty();
        assertThat(resolved.getSubOrganizationIds()).containsExactly(subA1);
    }

    @Test
    void overlayIsNotTheManagedEntity() {
        // One transaction, as in a request handler: the managed admin row is in the persistence
        // context, and anything changed on it would be flushed.
        transactionTemplate.executeWithoutResult(status -> {
            User managed = userRepository.findById(admin.getId()).orElseThrow();

            User resolved = effectiveUserService.resolve(assumedAuth(orgA, null)).orElseThrow();
            assertThat(resolved).isNotSameAs(managed);
            // Even a careless caller editing the copy's collections must not reach the managed row.
            resolved.getOrganizationIds().add(orgB);
            resolved.getRoleIds().add("leaked-role");
            resolved.getRecentAssumedRoles().add(new RecentAssumption("leaked-role", null, null));

            entityManager.flush();
            entityManager.clear();
        });

        User reloaded = userRepository.findById(admin.getId()).orElseThrow();
        assertThat(reloaded.getIsInternal()).isTrue();
        assertThat(reloaded.getOrganizationIds()).isEmpty();
        assertThat(reloaded.getSubOrganizationIds()).isEmpty();
        assertThat(reloaded.getRoleIds()).doesNotContain("leaked-role");
        assertThat(reloaded.getRecentAssumedRoles()).isEmpty();
    }

    @Test
    void orgAccessFollowsAssumption() {
        var wholeOrg = accessScopeService.resolveOrgAccess(assumedAuth(orgA, null));
        assertThat(wholeOrg.permits(appA)).isTrue();
        assertThat(wholeOrg.permits(appA1)).isTrue();
        assertThat(wholeOrg.permits(appB)).isFalse();

        var subOrgOnly = accessScopeService.resolveOrgAccess(assumedAuth(orgA, subA1));
        assertThat(subOrgOnly.permits(appA1)).isTrue();
        assertThat(subOrgOnly.permits(appA)).isFalse();
        assertThat(subOrgOnly.permits(appB)).isFalse();
    }

    @Test
    void ownedScopeFollowsAssumption() {
        User effective = effectiveUserService.resolve(assumedAuth(orgA, null)).orElseThrow();

        assertThat(accessScopeService.ownedApplicationIds(effective))
                .contains(appA.getId(), appA1.getId())
                .doesNotContain(appB.getId());
        assertThat(accessScopeService.ownsApplication(effective, appA)).isTrue();
        assertThat(accessScopeService.ownsApplication(effective, appB)).isFalse();
        assertThat(accessScopeService.ownedOrganizationIds(effective)).containsExactly(orgA);
        // The real admin row, looked up by id, still owns nothing: the overlay never touched it.
        assertThat(accessScopeService.ownedApplicationIds(admin.getId())).isEmpty();
    }

    @Test
    void adminsOwnAssignmentsAreIgnoredUnderAnExternalAssumption() {
        appB.setAssignedUsers(new ArrayList<>(List.of(AssignedUser.builder()
                .userId(admin.getId()).displayName("admin").accessLevel("WRITE").build())));
        appB = applicationRepository.save(appB);

        Authentication owned = new AssumedRoleAuthenticationToken("admin",
                List.of(new SimpleGrantedAuthority(Permission.APPLICATIONS_READ_OWNED.getPermission()),
                        new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_OWNED.getPermission())),
                new AssumedRole("client-role", orgA, null));
        User effective = effectiveUserService.resolve(owned).orElseThrow();

        // User-overload paths.
        assertThat(accessScopeService.isAppLevelRestricted(effective)).isFalse();
        assertThat(accessScopeService.ownedApplicationIds(effective))
                .containsExactlyInAnyOrder(appA.getId(), appA1.getId());
        assertThat(accessScopeService.ownsApplication(effective, appB)).isFalse();
        assertThat(accessScopeService.canWriteApplication(effective, appB)).isFalse();
        assertThat(accessScopeService.canWriteApplication(effective, appA)).isTrue();
        assertThat(accessScopeService.ownedOrganizationIds(effective)).containsExactly(orgA);

        // Authentication paths.
        var orgAccess = accessScopeService.resolveOrgAccess(owned);
        assertThat(orgAccess.permits(appA)).isTrue();
        assertThat(orgAccess.permits(appA1)).isTrue();
        assertThat(orgAccess.permits(appB)).isFalse();
        assertThat(accessScopeService.resolveAssessmentScope(owned).appIds())
                .containsExactlyInAnyOrder(appA.getId(), appA1.getId());
        assertThatThrownBy(() -> accessScopeService.checkApplicationAccess(owned, appB))
                .isInstanceOf(AccessDeniedException.class);
        accessScopeService.checkApplicationAccess(owned, appA);

        // Without the assumption the real assignment still applies.
        assertThat(accessScopeService.isAppLevelRestricted(admin.getId())).isTrue();
        assertThat(accessScopeService.ownedApplicationIds(admin.getId())).containsExactly(appB.getId());
    }

    @Test
    void assumedOrganizationThatNoLongerExistsYieldsNothing() {
        organizationRepository.deleteById(orgA);

        var access = accessScopeService.resolveOrgAccess(assumedAuth(orgA, null));
        assertThat(access.permits(appA)).isFalse();
        assertThat(access.permits(appA1)).isFalse();
        assertThat(access.permits(appB)).isFalse();

        var subAccess = accessScopeService.resolveOrgAccess(assumedAuth(orgA, subA1));
        assertThat(subAccess.permits(appA)).isFalse();
        assertThat(subAccess.permits(appA1)).isFalse();
        assertThat(subAccess.permits(appB)).isFalse();
    }

    @Test
    void subOrganizationOfAnotherOrganizationYieldsNothing() {
        // A sub-organization id paired with an organization it does not belong to is not honoured.
        var access = accessScopeService.resolveOrgAccess(assumedAuth(orgB, subA1));
        assertThat(access.permits(appA)).isFalse();
        assertThat(access.permits(appA1)).isFalse();
        assertThat(access.permits(appB)).isFalse();
    }

    // ── helpers ──────────────────────────────────────────────────────────────────

    private Authentication plainAuth() {
        return new UsernamePasswordAuthenticationToken("admin", null,
                List.of(new SimpleGrantedAuthority(RequiresPermissionAuthorizationManager.SUPER_ADMIN)));
    }

    private Authentication assumedAuth(String organizationId, String subOrganizationId) {
        return new AssumedRoleAuthenticationToken("admin",
                List.of(new SimpleGrantedAuthority(Permission.APPLICATIONS_READ_ORG.getPermission())),
                new AssumedRole("client-role", organizationId, subOrganizationId));
    }
}
