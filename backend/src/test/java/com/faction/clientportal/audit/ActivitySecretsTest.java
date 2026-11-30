package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.PasswordPolicyRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** No password, hash, key or token reaches the activity log, whichever record it belongs to. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActivitySecretsTest extends TestContainersConfig {

    private static final Pattern SECRET_NAME =
            Pattern.compile("(?i).*(password|secret|token|apikey|api_key|privatekey|credential).*");
    private static final String NEW_PASSWORD = "Brand-New-Passw0rd-42";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserActivityLogRepository logs;
    @Autowired private ActivityDescriptorRegistry registry;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordPolicyRepository passwordPolicies;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    @BeforeEach
    void setUp() {
        logs.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        passwordPolicies.deleteAll();
    }

    @Test
    void passwordChangeNeverStoresEitherValue() throws Exception {
        Role admin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(new ArrayList<>(List.of("super_admin"))).build());
        User adminUser = user("admin", admin);
        User carol = user("carol", null);
        String oldHash = carol.getPassword();

        Map<String, Object> body = new HashMap<>();
        body.put("username", "carol");
        body.put("email", "carol@test.com");
        body.put("firstName", "T");
        body.put("lastName", "U");
        body.put("password", NEW_PASSWORD);
        body.put("loginOption", "NATIVE");
        body.put("roleIds", List.of());
        body.put("isInternal", true);
        mockMvc.perform(put("/api/v1/users/" + carol.getId())
                        .header("Authorization", "Bearer " + jwtService.generateToken(adminUser.getUsername(),
                                List.of(new SimpleGrantedAuthority("super_admin"))))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        String newHash = userRepository.findById(carol.getId()).orElseThrow().getPassword();
        assertThat(newHash).isNotEqualTo(oldHash);
        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getChanges()).containsExactly(new FieldChange("Password", null, null)));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM user_activity_log");
        assertThat(rows).hasSize(1);
        rows.forEach(row -> row.values().forEach(value -> assertThat(String.valueOf(value))
                .doesNotContain(oldHash).doesNotContain(newHash).doesNotContain(NEW_PASSWORD)
                .doesNotContain("$2a$").doesNotContain("$2b$")));
    }

    @Test
    void everySecretFieldIsDeclaredSecret() {
        assertThat(registry.all()).isNotEmpty();
        for (ActivityRecordDescriptor<?> descriptor : registry.all()) {
            for (String property : properties(descriptor.entityType())) {
                if (SECRET_NAME.matcher(property).matches()) {
                    assertThat(descriptor.kindOf(property))
                            .as("%s.%s", descriptor.entityType().getSimpleName(), property)
                            .isEqualTo(ActivityRecordDescriptor.Kind.SECRET);
                }
            }
        }
    }

    @Test
    void everyPropertyOfADescribedRecordIsDeclared() {
        // Undeclared properties are safe (they show only that they changed), but every core
        // property is meant to have been decided on — and a declared name that is not a property
        // is a typo that would silently leave the real one undeclared.
        for (ActivityRecordDescriptor<?> descriptor : registry.all()) {
            if (descriptor.namingOnly()) continue;
            assertThat(descriptor.declaredProperties())
                    .as(descriptor.entityType().getSimpleName())
                    .isEqualTo(properties(descriptor.entityType()));
        }
    }

    @Test
    void aNamingOnlyDescriptorShowsNoValue() {
        // It names its record and nothing else: every property is hidden, and the only ones it may
        // declare are its secrets — which must be real properties.
        List<ActivityRecordDescriptor<?>> namingOnly = registry.all().stream()
                .filter(ActivityRecordDescriptor::namingOnly).toList();
        assertThat(namingOnly).extracting(ActivityRecordDescriptor::recordType)
                .contains("team", "retest", "API key", "sub-organization", "note");
        for (ActivityRecordDescriptor<?> descriptor : namingOnly) {
            String entity = descriptor.entityType().getSimpleName();
            Set<String> properties = properties(descriptor.entityType());
            assertThat(properties).as(entity).containsAll(descriptor.declaredProperties());
            properties.forEach(property -> assertThat(descriptor.kindOf(property)).as("%s.%s", entity, property)
                    .isIn(ActivityRecordDescriptor.Kind.IGNORE, ActivityRecordDescriptor.Kind.SECRET));
            String[] names = properties.toArray(String[]::new);
            Object[] after = new Object[names.length];
            Arrays.fill(after, "changed");
            assertThat(descriptor.diff(names, new Object[names.length], after)).as(entity).isEmpty();
        }
    }

    @Test
    void undeclaredPropertiesNeverLeakValues() {
        ActivityRecordDescriptor<Role> descriptor = ActivityRecordDescriptor.of(Role.class, "role")
                .field("name", "Name").build();

        List<FieldChange> changes = descriptor.diff(new String[] {"name", "description"},
                        new Object[] {"Auditor", "Reads the hidden-plan-A"},
                        new Object[] {"Auditor", "Reads the hidden-plan-B"})
                .stream().map(Supplier::get).toList();

        assertThat(descriptor.kindOf("description")).isEqualTo(ActivityRecordDescriptor.Kind.UNDECLARED);
        assertThat(changes).containsExactly(new FieldChange("Description", null, null));
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** The entity's persistent properties, without its id. */
    private Set<String> properties(Class<?> entity) {
        EntityType<?> type = entityManagerFactory.getMetamodel().entity(entity);
        String id = type.getId(type.getIdType().getJavaType()).getName();
        return type.getAttributes().stream().map(Attribute::getName).filter(name -> !name.equals(id))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private User user(String username, Role role) {
        return userRepository.save(User.builder().username(username).firstName("T").lastName("U")
                .email(username + "@test.com").password(passwordEncoder.encode("Correct-Horse-1"))
                .loginOption(LoginOption.NATIVE)
                .roleIds(role == null ? new ArrayList<>() : new ArrayList<>(List.of(role.getId())))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }
}
