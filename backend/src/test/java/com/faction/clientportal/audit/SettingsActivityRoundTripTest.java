package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.AiProviderConfigRepository;
import com.faction.clientportal.repository.AssessmentWorkflowRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.support.Repositories;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every setting the activity log describes, edited through its real endpoint: the row must be about
 * that setting and must carry what changed. Settings are described only in a request whose handler
 * declares their type, so an endpoint that edits a setting while declaring anything else loses all
 * of its detail — this catches that from the setting's side. The cases are keyed by the record
 * types in the registry, so a new setting without a case here fails.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SettingsActivityRoundTripTest extends TestContainersConfig {

    @FunctionalInterface
    private interface Edit {
        MockHttpServletRequestBuilder request() throws Exception;
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ApplicationContext applicationContext;
    @Autowired private ActivityDescriptorRegistry registry;
    @Autowired private UserActivityLogRepository logs;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private AiProviderConfigRepository aiProviders;
    @Autowired private AssessmentWorkflowRepository workflows;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private String token;
    private final Map<Class<?>, List<Object>> saved = new HashMap<>();

    /** How to make one small, valid edit to each setting through the endpoint that owns it. */
    private Map<String, Edit> edits() {
        Map<String, Edit> edits = new LinkedHashMap<>();
        edits.put("password policy", () -> {
            ObjectNode policy = current("/api/v1/config/password-policy");
            policy.put("minimumLength", policy.path("minimumLength").asInt(8) + 1);
            return json(put("/api/v1/config/password-policy"), policy.toString());
        });
        edits.put("log retention", () -> json(put("/api/v1/admin/logs/retention"), "{\"days\":123}"));
        edits.put("terminology settings", () -> json(put("/api/v1/config/terminology"),
                "{\"organizationSingular\":\"Client\",\"organizationPlural\":\"Clients\"}"));
        edits.put("region settings", () -> json(put("/api/v1/config/regions"), "[\"Mars\",\"Venus\"]"));
        edits.put("application ID settings", () -> json(put("/api/v1/admin/application-id-config"),
                "{\"prefix\":\"APPX\",\"nextNumber\":7,\"enabled\":true}"));
        edits.put("vulnerability ID settings", () -> json(put("/api/v1/admin/vulnerability-id-config"),
                "{\"prefix\":\"RTRIP\"}"));
        edits.put("organizational dashboard settings", () -> json(put("/api/v1/organization-dashboard/config"),
                "{\"showExceptions\":false,\"showPlannedRemediation\":true,\"exceptionsTrackedAsOpen\":false}"));
        edits.put("email settings", () -> json(put("/api/v1/admin/email-config"),
                "{\"fromName\":\"Round Trip Sender\"}"));
        edits.put("email notification settings", () -> json(put("/api/v1/admin/email-notification-config"),
                "{\"pastDueRepeatCount\":4}"));
        edits.put("web search settings", () -> json(put("/api/v1/admin/ai-config/web-search"),
                "{\"allowInAskAi\":true}"));
        edits.put("AI anonymization settings", () -> json(put("/api/v1/admin/ai-config/anonymization"),
                "{\"scoreThreshold\":0.42}"));
        edits.put("AI provider", () -> {
            AiProviderConfig provider = aiProviders.save(AiProviderConfig.builder().name("Before")
                    .providerType(AiProviderType.OPENAI).models(new ArrayList<>(List.of("gpt-4o")))
                    .defaultModel("gpt-4o").enabled(true)
                    .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
            return json(put("/api/v1/admin/ai-config/" + provider.getId()),
                    "{\"name\":\"After\",\"providerType\":\"OPENAI\",\"models\":[\"gpt-4o\"],"
                            + "\"defaultModel\":\"gpt-4o\",\"enabled\":true}");
        });
        edits.put("custom field settings", () -> json(put("/api/v1/entity-fields/APPLICATION"), """
                {"fieldDefinitions":[{"variableName":"round_trip","displayName":"Round Trip",
                  "fieldType":"STRING","required":false,"displayOrder":1,"fieldScope":"APPLICATION"}]}"""));
        edits.put("workflow", () -> {
            ObjectNode workflow = current("/api/v1/config/assessment-workflow");
            workflow.put("allowSelfPeerReview", !workflow.path("allowSelfPeerReview").asBoolean());
            return json(put("/api/v1/config/assessment-workflow"), workflow.toString());
        });
        return edits;
    }

    @BeforeEach
    void setUp() {
        logs.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        if (workflows.findById(AssessmentWorkflow.DEFAULT_ID).isEmpty()) {
            workflows.save(AssessmentWorkflow.defaultWorkflowBuilder()
                    .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        }
        Role admin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(new ArrayList<>(List.of("super_admin"))).build());
        userRepository.save(User.builder().username("admin").firstName("Ada").lastName("Admin")
                .email("admin@test.com").password(passwordEncoder.encode("Correct-Horse-1"))
                .loginOption(LoginOption.NATIVE).roleIds(new ArrayList<>(List.of(admin.getId())))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        token = jwtService.generateToken("admin", List.of(new SimpleGrantedAuthority("super_admin")));
        // Settings are shared by every test class: put each back exactly as it was.
        for (ActivityRecordDescriptor<?> descriptor : settings()) {
            List<Object> rows = new ArrayList<>();
            repository(descriptor.entityType()).findAll().forEach(rows::add);
            saved.put(descriptor.entityType(), rows);
        }
    }

    @AfterEach
    void restore() {
        logs.deleteAll();
        saved.forEach((type, rows) -> {
            CrudRepository<Object, Object> repository = repository(type);
            repository.deleteAll();
            repository.saveAll(rows);
        });
        userRepository.deleteAll();
        roleRepository.deleteAll();
    }

    @Test
    void everySettingEditedThroughItsEndpointIsLoggedAsThatSettingWithItsChanges() throws Exception {
        Map<String, Edit> edits = edits();
        List<String> types = settings().stream().map(ActivityRecordDescriptor::recordType).distinct().toList();

        assertThat(edits.keySet()).as("a case for every setting the activity log describes")
                .containsAll(types);
        assertThat(types).as("no case for a setting the registry no longer describes")
                .containsAll(edits.keySet());

        for (String type : types) {
            logs.deleteAll();
            mockMvc.perform(edits.get(type).request().header("Authorization", "Bearer " + token))
                    .andExpect(status().is2xxSuccessful());

            assertThat(logs.findAll()).as(type).singleElement().satisfies(row -> {
                assertThat(row.getRecordType()).as(type).isEqualTo(type);
                assertThat(row.getChanges()).as("%s changes", type).isNotEmpty();
            });
        }
    }

    private List<ActivityRecordDescriptor<?>> settings() {
        // Core's only: the paid edition's settings, which run this suite too, keep their own cases.
        return registry.all().stream()
                .filter(ActivityRecordDescriptor::onlyWhenDeclared)
                .filter(descriptor -> CoreClasses.contains(descriptor.entityType()))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private CrudRepository<Object, Object> repository(Class<?> entityType) {
        return (CrudRepository<Object, Object>) new Repositories(applicationContext).getRepositoryFor(entityType)
                .orElseThrow(() -> new IllegalStateException("No repository for " + entityType));
    }

    private ObjectNode current(String path) throws Exception {
        String body = mockMvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return (ObjectNode) objectMapper.readTree(body).get("data");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
