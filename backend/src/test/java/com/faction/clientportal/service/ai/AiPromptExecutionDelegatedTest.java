package com.faction.clientportal.service.ai;

import com.faction.clientportal.dto.AiGenerationResponse;
import com.faction.clientportal.dto.AskAiRequest;
import com.faction.clientportal.dto.ExecuteAiPromptRequest;
import com.faction.clientportal.dto.SuggestAiTitleRequest;
import com.faction.clientportal.dto.TestAiProviderRequest;
import com.faction.clientportal.dto.TestAiProviderResponse;
import com.faction.clientportal.model.AiAnonymizationConfig;
import com.faction.clientportal.model.AiPromptTemplate;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.WebSearchConfig;
import com.faction.clientportal.repository.AiPromptTemplateRepository;
import com.faction.clientportal.repository.AiProviderConfigRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.service.AiAnonymizationConfigService;
import com.faction.clientportal.service.AiProviderConfigService;
import com.faction.clientportal.service.AssessmentService;
import com.faction.clientportal.service.WebSearchConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test (no Spring context): the service is wired by hand with a fake runner and mocks.
 * Anonymization uses the real service driven by its built-in secret patterns, so the masking
 * assertions exercise real mask/restore behavior without needing a detector container.
 */
class AiPromptExecutionDelegatedTest {

    private static final String RAW_SECRET = "AKIAIOSFODNN7EXAMPLE";

    private final List<DelegatedAiRunner.RunRequest> seen = new ArrayList<>();
    private Function<DelegatedAiRunner.RunRequest, DelegatedAiRunner.RunResult> behavior;
    private int runnerCalls;
    private String testedUser;

    private final DelegatedAiRunner fakeRunner = new DelegatedAiRunner() {
        @Override public List<Kind> kinds() { return List.of(new Kind("k", "K")); }
        @Override public RunResult run(RunRequest request) {
            runnerCalls++;
            seen.add(request);
            return behavior.apply(request);
        }
        @Override public TestAiProviderResponse test(String delegateKey, String username) {
            testedUser = username;
            return TestAiProviderResponse.builder().success(true).message("ok " + delegateKey).build();
        }
    };

    private AiPromptTemplateRepository templates;
    private AiProviderConfigRepository providers;
    private AiChatClient chatClient;
    private AiToolExecutor toolExecutor;
    private AiCallObserver observer;
    private AiTokenUsageService tokenUsage;
    private AiAnonymizationConfigService anonConfig;
    private AiPromptExecutionService service;
    private final Authentication auth = new UsernamePasswordAuthenticationToken("alice", "x");

    private AiProviderConfig delegated;

    @BeforeEach
    void setUp() {
        templates = mock(AiPromptTemplateRepository.class);
        providers = mock(AiProviderConfigRepository.class);
        AiProviderConfigService providerService = mock(AiProviderConfigService.class);
        AssessmentRepository assessments = mock(AssessmentRepository.class);
        AssessmentService assessmentService = mock(AssessmentService.class);
        WebSearchConfigService webSearch = mock(WebSearchConfigService.class);
        chatClient = mock(AiChatClient.class);
        toolExecutor = mock(AiToolExecutor.class);
        observer = mock(AiCallObserver.class);
        tokenUsage = mock(AiTokenUsageService.class);
        anonConfig = mock(AiAnonymizationConfigService.class);
        when(anonConfig.getOrCreate()).thenReturn(AiAnonymizationConfig.builder().build());
        AnonymizationService anonymization = new AnonymizationService(anonConfig, new ObjectMapper());

        when(webSearch.getOrCreate()).thenReturn(new WebSearchConfig());
        Assessment assessment = new Assessment();
        assessment.setId("a1");
        assessment.setName("Assessment One");
        when(assessments.findByIdAndDeletedAtIsNull("a1")).thenReturn(Optional.of(assessment));
        when(toolExecutor.buildToolDefinitions(anyBoolean())).thenReturn(List.of());

        delegated = AiProviderConfig.builder().id("p1").name("Delegated").providerType(AiProviderType.DELEGATED)
                .delegateKey("k").enabled(true).build();
        when(providers.findById("p1")).thenReturn(Optional.of(delegated));
        when(providers.findAll()).thenReturn(List.of(delegated));

        AiPromptTemplate template = new AiPromptTemplate();
        template.setId("t1");
        template.setName("Template");
        template.setPrompt("Write it");
        template.setEnabled(true);
        template.setProviderId("p1");
        template.setModel("admin-model");
        when(templates.findById("t1")).thenReturn(Optional.of(template));

        service = new AiPromptExecutionService(templates, providers, providerService, assessments,
                assessmentService, webSearch, chatClient, toolExecutor, anonymization, observer, tokenUsage,
                fakeRunner);
        behavior = r -> new DelegatedAiRunner.RunResult("<p>ok</p>", "user-model", new AiTokenUsage(3, 4),
                List.of(AiChatMessage.user("hi")));
    }

    private AiGenerationResponse executeTemplate() {
        ExecuteAiPromptRequest req = new ExecuteAiPromptRequest();
        req.setPromptId("t1");
        req.setAssessmentId("a1");
        return service.executePrompt(req, auth);
    }

    private void enableAnonymization() {
        when(anonConfig.getOrCreate()).thenReturn(AiAnonymizationConfig.builder().enabled(true).build());
    }

    @Test
    void delegatedPrompt_RunsAsCallingUser_WithRunnerModel() {
        AiGenerationResponse response = executeTemplate();

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("<p>ok</p>");
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).username()).isEqualTo("alice");
        assertThat(seen.get(0).delegateKey()).isEqualTo("k");
        assertThat(seen.get(0).maxToolCalls()).isEqualTo(30);
        verify(tokenUsage).record(eq("alice"), eq("Delegated"), eq("user-model"), eq(new AiTokenUsage(3, 4)));
        verify(observer).record(any(), eq("Delegated"), eq("user-model"), anyBoolean(), any(),
                eq(List.of(AiChatMessage.user("hi"))), any(), eq(true), any(), org.mockito.ArgumentMatchers.anyLong(),
                eq(new AiTokenUsage(3, 4)));
        verify(chatClient, never()).chat(any(), any(), any(), any(), any(), any());
    }

    @Test
    void delegatedPrompt_ToolResultsAreMaskedBeforeLeaving() {
        enableAnonymization();
        when(toolExecutor.execute(any(), any(), anyBoolean()))
                .thenReturn("{\"description\":\"key " + RAW_SECRET + " exposed\"}");
        List<String> handed = new ArrayList<>();
        behavior = r -> {
            String masked = r.maskedToolHandler().apply(new AiToolCall("c1", "get_vulnerability", "{}"));
            handed.add(masked);
            String placeholder = masked.substring(masked.indexOf("[["), masked.indexOf("]]") + 2);
            return new DelegatedAiRunner.RunResult("<p>Found " + placeholder + "</p>", "m", AiTokenUsage.NONE,
                    List.of());
        };

        AiGenerationResponse response = executeTemplate();

        assertThat(handed).hasSize(1);
        assertThat(handed.get(0)).doesNotContain(RAW_SECRET).contains("[[SECRET_1]]");
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("<p>Found " + RAW_SECRET + "</p>");
    }

    @Test
    void delegatedPrompt_StopsAfterMaxToolCalls() {
        when(toolExecutor.execute(any(), any(), anyBoolean())).thenReturn("{}");
        int[] completed = {0};
        behavior = r -> {
            for (int i = 0; i < r.maxToolCalls() + 1; i++) {
                r.maskedToolHandler().apply(new AiToolCall("c" + i, "get_vulnerability", "{}"));
                completed[0]++;
            }
            return new DelegatedAiRunner.RunResult("<p>x</p>", "m", AiTokenUsage.NONE, List.of());
        };

        AiGenerationResponse response = executeTemplate();

        // 30 tool calls are answered; the 31st is refused, which fails the request (the runner reports TOOL_LIMIT)
        assertThat(completed[0]).isEqualTo(30);
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getAction()).isNull();
        assertThat(response.getMessage()).contains("allowed number of tool calls (30)");
    }

    @Test
    void delegatedPrompt_ThirtyToolCalls_Succeeds() {
        when(toolExecutor.execute(any(), any(), anyBoolean())).thenReturn("{}");
        behavior = r -> {
            for (int i = 0; i < 30; i++) {
                r.maskedToolHandler().apply(new AiToolCall("c" + i, "get_vulnerability", "{}"));
            }
            return new DelegatedAiRunner.RunResult("<p>summary</p>", "m", AiTokenUsage.NONE, List.of());
        };

        AiGenerationResponse response = executeTemplate();

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("<p>summary</p>");
    }

    @Test
    void nonDelegatedPrompt_ToolLoopStillStopsAfterSixTurns() {
        AiProviderConfig plain = AiProviderConfig.builder().id("p2").name("Plain")
                .providerType(AiProviderType.OPENAI).enabled(true).defaultModel("gpt").build();
        when(providers.findAll()).thenReturn(List.of(plain));
        when(toolExecutor.execute(any(), any(), anyBoolean())).thenReturn("{}");
        // the model never stops asking for tools, two at a time
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any())).thenReturn(new AiChatResponse(null,
                List.of(new AiToolCall("a", "get_vulnerability", "{}"), new AiToolCall("b", "get_vulnerability", "{}"))));

        AskAiRequest req = new AskAiRequest();
        req.setAssessmentId("a1");
        req.setQuestion("q");
        AiGenerationResponse response = service.ask(req, auth);

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).contains("allowed number of steps");
        verify(chatClient, org.mockito.Mockito.times(6)).chat(any(), any(), any(), any(), any(), any());
        verify(toolExecutor, org.mockito.Mockito.times(12)).execute(any(), any(), anyBoolean());
        assertThat(runnerCalls).isZero();
    }

    @Test
    void delegatedPrompt_ActionRequired_ReturnsActionNotError() {
        behavior = r -> {
            throw new DelegatedAiActionRequiredException(
                    DelegatedAiActionRequiredException.Action.CONNECT_ACCOUNT, "k", "Connect your account.");
        };

        AiGenerationResponse response = executeTemplate();

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getAction()).isEqualTo("CONNECT_ACCOUNT");
        assertThat(response.getDelegateKey()).isEqualTo("k");
        assertThat(response.getMessage()).isEqualTo("Connect your account.");
        verify(observer).record(any(), eq("Delegated"), eq(null), anyBoolean(), any(), any(), any(), eq(false),
                eq("Connect your account."), org.mockito.ArgumentMatchers.anyLong(), any());
        verify(tokenUsage).record(eq("alice"), eq("Delegated"), eq(null), any());
    }

    @Test
    void nonDelegatedPrompt_Unchanged() {
        AiProviderConfig plain = AiProviderConfig.builder().id("p2").name("Plain")
                .providerType(AiProviderType.OPENAI).enabled(true).defaultModel("gpt").build();
        when(providers.findAll()).thenReturn(List.of(plain));
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any()))
                .thenReturn(new AiChatResponse("<p>plain</p>", null));

        AskAiRequest req = new AskAiRequest();
        req.setAssessmentId("a1");
        req.setQuestion("q");
        AiGenerationResponse response = service.ask(req, auth);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("<p>plain</p>");
        assertThat(runnerCalls).isZero();
    }

    @Test
    void delegatedDefault_AppliesToAskAndSuggestTitle() {
        AskAiRequest ask = new AskAiRequest();
        ask.setAssessmentId("a1");
        ask.setQuestion("q");
        assertThat(service.ask(ask, auth).isSuccess()).isTrue();
        assertThat(runnerCalls).isEqualTo(1);

        behavior = r -> new DelegatedAiRunner.RunResult("\"Weak TLS Configuration.\"\nextra", "m",
                AiTokenUsage.NONE, List.of());
        SuggestAiTitleRequest title = new SuggestAiTitleRequest();
        title.setAssessmentId("a1");
        title.setDescription("<p>TLS 1.0 is enabled</p>");
        AiGenerationResponse response = service.suggestTitle(title, auth);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("Weak TLS Configuration");
        assertThat(runnerCalls).isEqualTo(2);
        assertThat(seen.get(1).tools()).isEmpty();
        assertThat(seen.get(1).username()).isEqualTo("alice");
        verify(chatClient, never()).chat(any(), any(), any(), any(), any(), any());
    }

    // ---- explicit default provider ------------------------------------------------------------------------------

    private AiProviderConfig openAiWithDefaultModel() {
        return AiProviderConfig.builder().id("p-openai").name("OpenAI")
                .providerType(AiProviderType.OPENAI).enabled(true).models(List.of("gpt")).defaultModel("gpt").build();
    }

    /** Named after OpenAI on purpose: neither the default-model rule nor name order would ever pick it. */
    private AiProviderConfig copilot(boolean isDefault) {
        return AiProviderConfig.builder().id("p-copilot").name("Zz Copilot").providerType(AiProviderType.DELEGATED)
                .delegateKey("k").enabled(true).defaultProvider(isDefault).build();
    }

    private AskAiRequest askRequest() {
        AskAiRequest ask = new AskAiRequest();
        ask.setAssessmentId("a1");
        ask.setQuestion("q");
        return ask;
    }

    private SuggestAiTitleRequest titleRequest() {
        SuggestAiTitleRequest title = new SuggestAiTitleRequest();
        title.setAssessmentId("a1");
        title.setDescription("<p>TLS 1.0 is enabled</p>");
        return title;
    }

    @Test
    void explicitDefault_DelegatedWinsOverProviderWithDefaultModel_ForAskAndSuggestTitle() {
        when(providers.findAll()).thenReturn(List.of(openAiWithDefaultModel(), copilot(true)));

        AiGenerationResponse asked = service.ask(askRequest(), auth);
        assertThat(asked.isSuccess()).isTrue();
        assertThat(runnerCalls).isEqualTo(1);

        behavior = r -> new DelegatedAiRunner.RunResult("Weak TLS Configuration", "m", AiTokenUsage.NONE, List.of());
        AiGenerationResponse titled = service.suggestTitle(titleRequest(), auth);
        assertThat(titled.isSuccess()).isTrue();
        assertThat(titled.getContent()).isEqualTo("Weak TLS Configuration");
        assertThat(runnerCalls).isEqualTo(2);
        assertThat(seen).allSatisfy(r -> assertThat(r.delegateKey()).isEqualTo("k"));
        verify(chatClient, never()).chat(any(), any(), any(), any(), any(), any());
    }

    @Test
    void explicitDefault_NonDelegated_WinsOverNameOrder() {
        AiProviderConfig first = AiProviderConfig.builder().id("p-a").name("Alpha").providerType(AiProviderType.OPENAI)
                .enabled(true).models(List.of("a-model")).defaultModel("a-model").build();
        AiProviderConfig chosen = AiProviderConfig.builder().id("p-b").name("Beta").providerType(AiProviderType.OPENAI)
                .enabled(true).models(List.of("b-model")).defaultModel("b-model").defaultProvider(true).build();
        when(providers.findAll()).thenReturn(List.of(first, chosen));
        when(chatClient.chat(any(), any(), any(), any(), any(), any())).thenReturn(new AiChatResponse("<p>b</p>", null));

        assertThat(service.ask(askRequest(), auth).isSuccess()).isTrue();
        verify(chatClient).chat(eq(chosen), any(), eq("b-model"), any(), any(), any());
    }

    @Test
    void noExplicitDefault_ImplicitRuleUnchanged() {
        // a provider with a default model beats a delegated one, whatever the names
        when(providers.findAll()).thenReturn(List.of(openAiWithDefaultModel(), copilot(false)));
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any()))
                .thenReturn(new AiChatResponse("<p>openai</p>", null));
        assertThat(service.ask(askRequest(), auth).getContent()).isEqualTo("<p>openai</p>");
        assertThat(runnerCalls).isZero();

        // with no default model anywhere: the first enabled provider by name
        AiProviderConfig delegatedFirst = AiProviderConfig.builder().id("p-d").name("Aa Copilot")
                .providerType(AiProviderType.DELEGATED).delegateKey("k").enabled(true).build();
        AiProviderConfig noModel = AiProviderConfig.builder().id("p-n").name("Bb OpenAI")
                .providerType(AiProviderType.OPENAI).enabled(true).models(List.of("m")).build();
        when(providers.findAll()).thenReturn(List.of(noModel, delegatedFirst));
        assertThat(service.ask(askRequest(), auth).isSuccess()).isTrue();
        assertThat(runnerCalls).isEqualTo(1);
    }

    @Test
    void explicitDefault_Disabled_IsIgnored() {
        AiProviderConfig disabledDefault = copilot(true);
        disabledDefault.setEnabled(false);
        when(providers.findAll()).thenReturn(List.of(openAiWithDefaultModel(), disabledDefault));
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any()))
                .thenReturn(new AiChatResponse("<p>openai</p>", null));

        assertThat(service.ask(askRequest(), auth).getContent()).isEqualTo("<p>openai</p>");
        assertThat(runnerCalls).isZero();
    }

    @Test
    void delegatedTest_RunnerThrows_ReturnsFailure_NeverThrows() {
        DelegatedAiRunner throwing = new DelegatedAiRunner() {
            @Override public List<Kind> kinds() { return List.of(new Kind("k", "K")); }
            @Override public RunResult run(RunRequest request) { throw new UnsupportedOperationException(); }
            @Override public TestAiProviderResponse test(String delegateKey, String username) {
                throw new IllegalStateException("runner exploded");
            }
        };
        AiProviderConfigService real = new AiProviderConfigService(providers, null, null, null, new ObjectMapper(),
                throwing);
        TestAiProviderRequest req = new TestAiProviderRequest();
        req.setId("p1");

        TestAiProviderResponse response = real.testProvider(req, "alice");

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).isEqualTo("The delegated provider could not be tested.");
        assertThat(response.getMessage()).doesNotContain("exploded");
    }

    @Test
    void delegatedTest_UsesCallersUsername() {
        AiProviderConfigService real = new AiProviderConfigService(providers, null, null, null, new ObjectMapper(),
                fakeRunner);
        TestAiProviderRequest req = new TestAiProviderRequest();
        req.setId("p1");

        TestAiProviderResponse response = real.testProvider(req, "alice");

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getMessage()).isEqualTo("ok k");
        assertThat(testedUser).isEqualTo("alice");
    }
}
