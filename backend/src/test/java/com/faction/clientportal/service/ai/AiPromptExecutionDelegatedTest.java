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
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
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

    private static final String EXT_CLAUSE = "You may also use ext_tool.";
    private static final AiToolDefinition EXT_TOOL = new AiToolDefinition("ext_tool", "An extension tool",
            Map.of("path", Map.of("type", "string")), List.of("path"));

    // What the fake extension offers and answers, and what it was handed
    private List<AiToolDefinition> extOffered;
    private RuntimeException extDefinitionsFailure;
    private String extClause = EXT_CLAUSE;
    private Function<AiToolCall, String> extAnswer;
    private final List<AiToolExtension.RunContext> extContexts = new ArrayList<>();
    private final List<AiToolCall> extCalls = new ArrayList<>();

    private final AiToolExtension fakeExtension = new AiToolExtension() {
        @Override public Set<String> toolNames() { return Set.of("ext_tool"); }
        @Override public List<AiToolDefinition> definitions(RunContext ctx) {
            extContexts.add(ctx);
            if (extDefinitionsFailure != null) throw extDefinitionsFailure;
            return extOffered;
        }
        @Override public String systemPromptClause(RunContext ctx) { return extClause; }
        @Override public String execute(AiToolCall call, RunContext ctx) {
            extCalls.add(call);
            return extAnswer.apply(call);
        }
    };

    private AiPromptTemplateRepository templates;
    private AiProviderConfigRepository providers;
    private AiProviderConfigService providerService;
    private AssessmentRepository assessments;
    private AssessmentService assessmentService;
    private WebSearchConfigService webSearch;
    private AnonymizationService anonymization;
    private AiPromptTemplate template;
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
        providerService = mock(AiProviderConfigService.class);
        assessments = mock(AssessmentRepository.class);
        assessmentService = mock(AssessmentService.class);
        webSearch = mock(WebSearchConfigService.class);
        chatClient = mock(AiChatClient.class);
        toolExecutor = mock(AiToolExecutor.class);
        observer = mock(AiCallObserver.class);
        tokenUsage = mock(AiTokenUsageService.class);
        anonConfig = mock(AiAnonymizationConfigService.class);
        when(anonConfig.getOrCreate()).thenReturn(AiAnonymizationConfig.builder().build());
        anonymization = new AnonymizationService(anonConfig, new ObjectMapper());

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

        template = new AiPromptTemplate();
        template.setId("t1");
        template.setName("Template");
        template.setPrompt("Write it");
        template.setEnabled(true);
        template.setProviderId("p1");
        template.setModel("admin-model");
        when(templates.findById("t1")).thenReturn(Optional.of(template));

        service = newService(toolExecutor, anonymization, new NoOpAiToolExtension());
        behavior = r -> new DelegatedAiRunner.RunResult("<p>ok</p>", "user-model", new AiTokenUsage(3, 4),
                List.of(AiChatMessage.user("hi")));
        extOffered = List.of(EXT_TOOL);
        extAnswer = call -> "{\"ok\":true}";
    }

    private AiPromptExecutionService newService(AiToolExecutor executor, AnonymizationService anon,
                                                AiToolExtension extension) {
        return new AiPromptExecutionService(templates, providers, providerService, assessments,
                assessmentService, webSearch, chatClient, executor, anon, observer, tokenUsage,
                fakeRunner, extension);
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
    void ask_AppendResult_TellsTheModelToWriteOnlyNewContent() {
        AskAiRequest append = new AskAiRequest();
        append.setAssessmentId("a1");
        append.setQuestion("summarize the findings");
        append.setCurrentText("<p>existing note</p>");
        append.setAppendResult(true);
        assertThat(service.ask(append, auth).isSuccess()).isTrue();

        AskAiRequest replace = new AskAiRequest();
        replace.setAssessmentId("a1");
        replace.setQuestion("summarize the findings");
        replace.setCurrentText("<p>existing note</p>");
        assertThat(service.ask(replace, auth).isSuccess()).isTrue();

        assertThat(seen).hasSize(2);
        assertThat(seen.get(0).maskedUserMessage())
                .contains("existing note")
                .endsWith(AiPromptExecutionService.APPEND_CLAUSE);
        assertThat(seen.get(1).maskedUserMessage())
                .contains("existing note")
                .doesNotContain("added below the current content");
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
    private AiProviderConfig delegatedProvider(boolean isDefault) {
        return AiProviderConfig.builder().id("p-delegated").name("Zz Delegated").providerType(AiProviderType.DELEGATED)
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
        when(providers.findAll()).thenReturn(List.of(openAiWithDefaultModel(), delegatedProvider(true)));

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
        when(providers.findAll()).thenReturn(List.of(openAiWithDefaultModel(), delegatedProvider(false)));
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any()))
                .thenReturn(new AiChatResponse("<p>openai</p>", null));
        assertThat(service.ask(askRequest(), auth).getContent()).isEqualTo("<p>openai</p>");
        assertThat(runnerCalls).isZero();

        // with no default model anywhere: the first enabled provider by name
        AiProviderConfig delegatedFirst = AiProviderConfig.builder().id("p-d").name("Aa Delegated")
                .providerType(AiProviderType.DELEGATED).delegateKey("k").enabled(true).build();
        AiProviderConfig noModel = AiProviderConfig.builder().id("p-n").name("Bb OpenAI")
                .providerType(AiProviderType.OPENAI).enabled(true).models(List.of("m")).build();
        when(providers.findAll()).thenReturn(List.of(noModel, delegatedFirst));
        assertThat(service.ask(askRequest(), auth).isSuccess()).isTrue();
        assertThat(runnerCalls).isEqualTo(1);
    }

    @Test
    void explicitDefault_Disabled_IsIgnored() {
        AiProviderConfig disabledDefault = delegatedProvider(true);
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

    // ---- tool extension seam -----------------------------------------------------------------------------------

    private static final String NOT_OFFERED = "{\"error\":\"That tool is not available for this request.\"}";

    private AiGenerationResponse executeTemplate(String currentText) {
        ExecuteAiPromptRequest req = new ExecuteAiPromptRequest();
        req.setPromptId("t1");
        req.setAssessmentId("a1");
        req.setCurrentText(currentText);
        return service.executePrompt(req, auth);
    }

    private static List<String> toolNames(List<AiToolDefinition> tools) {
        return tools.stream().map(AiToolDefinition::getName).toList();
    }

    /** The first placeholder in the masked message the runner saw. */
    private static String placeholderIn(String masked) {
        return masked.substring(masked.indexOf("[["), masked.indexOf("]]") + 2);
    }

    @Test
    void extensionTools_areOfferedWithTheirClause() {
        service = newService(toolExecutor, anonymization, fakeExtension);

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(toolNames(seen.get(0).tools())).contains("ext_tool");
        assertThat(seen.get(0).systemPrompt()).endsWith(EXT_CLAUSE);
        assertThat(extContexts).hasSize(1);
    }

    @Test
    void extensionOfferingNothing_changesNothing() {
        when(toolExecutor.buildToolDefinitions(anyBoolean())).thenReturn(List.of(
                new AiToolDefinition("get_vulnerability", "d", Map.of(), List.of())));
        executeTemplate();
        DelegatedAiRunner.RunRequest withNoOp = seen.get(0);

        extOffered = List.of();
        service = newService(toolExecutor, anonymization, fakeExtension);
        executeTemplate();
        DelegatedAiRunner.RunRequest withEmpty = seen.get(1);

        assertThat(extContexts).hasSize(1);
        assertThat(withEmpty.tools()).isEqualTo(withNoOp.tools());
        assertThat(withEmpty.systemPrompt()).isEqualTo(withNoOp.systemPrompt());
    }

    @Test
    void runContext_carriesAssessmentUserProviderPromptAndAction() {
        service = newService(toolExecutor, anonymization, fakeExtension);

        executeTemplate();
        service.ask(askRequest(), auth);

        assertThat(extContexts).hasSize(2);
        AiToolExtension.RunContext prompt = extContexts.get(0);
        assertThat(prompt.assessment().getId()).isEqualTo("a1");
        assertThat(prompt.username()).isEqualTo("alice");
        assertThat(prompt.provider()).isSameAs(delegated);
        assertThat(prompt.promptTemplateId()).isEqualTo("t1");
        assertThat(prompt.action()).isEqualTo("EXECUTE_PROMPT");
        AiToolExtension.RunContext asked = extContexts.get(1);
        assertThat(asked.assessment().getId()).isEqualTo("a1");
        assertThat(asked.username()).isEqualTo("alice");
        assertThat(asked.provider()).isSameAs(delegated);
        assertThat(asked.promptTemplateId()).isNull();
        assertThat(asked.action()).isEqualTo("ASK");
    }

    @Test
    void runContext_carriesWhetherWebToolsAreOffered_forPrompts() {
        service = newService(toolExecutor, anonymization, fakeExtension);

        template.setAllowWebAccess(true);
        executeTemplate();
        template.setAllowWebAccess(false);
        executeTemplate();

        assertThat(extContexts).hasSize(2);
        assertThat(extContexts.get(0).webAccess()).isTrue();
        assertThat(extContexts.get(1).webAccess()).isFalse();
        verify(toolExecutor).buildToolDefinitions(true);
        verify(toolExecutor).buildToolDefinitions(false);
    }

    @Test
    void runContext_carriesWhetherWebToolsAreOffered_forAsk() {
        service = newService(toolExecutor, anonymization, fakeExtension);

        when(webSearch.getOrCreate()).thenReturn(WebSearchConfig.builder().allowInAskAi(true).build());
        service.ask(askRequest(), auth);
        when(webSearch.getOrCreate()).thenReturn(WebSearchConfig.builder().allowInAskAi(false).build());
        service.ask(askRequest(), auth);

        assertThat(extContexts).hasSize(2);
        assertThat(extContexts.get(0).webAccess()).isTrue();
        assertThat(extContexts.get(1).webAccess()).isFalse();
    }

    @Test
    void extensionDefinitionsThrowing_runCompletesWithoutExtensionTools() {
        when(toolExecutor.buildToolDefinitions(anyBoolean())).thenReturn(List.of(
                new AiToolDefinition("get_vulnerability", "d", Map.of(), List.of())));
        service = newService(toolExecutor, anonymization, fakeExtension);
        extDefinitionsFailure = new IllegalStateException("boom");

        AiGenerationResponse response = executeTemplate();

        assertThat(response.isSuccess()).isTrue();
        assertThat(toolNames(seen.get(0).tools())).containsExactly("get_vulnerability");
        assertThat(seen.get(0).systemPrompt()).doesNotContain(EXT_CLAUSE);
    }

    @Test
    void extensionDefinitionsNull_runCompletesWithoutExtensionTools() {
        when(toolExecutor.buildToolDefinitions(anyBoolean())).thenReturn(List.of(
                new AiToolDefinition("get_vulnerability", "d", Map.of(), List.of())));
        service = newService(toolExecutor, anonymization, fakeExtension);
        extOffered = null;
        List<String> results = new ArrayList<>();
        behavior = r -> {
            results.add(r.maskedToolHandler().apply(new AiToolCall("c1", "ext_tool", "{\"path\":\"x\"}")));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        AiGenerationResponse response = executeTemplate();

        assertThat(response.isSuccess()).isTrue();
        assertThat(toolNames(seen.get(0).tools())).containsExactly("get_vulnerability");
        assertThat(seen.get(0).systemPrompt()).doesNotContain(EXT_CLAUSE);
        assertThat(results).containsExactly(NOT_OFFERED);
        assertThat(extCalls).isEmpty();
    }

    @Test
    void extensionClauseNull_isTreatedAsEmpty() {
        service = newService(toolExecutor, anonymization, fakeExtension);
        extClause = null;

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(toolNames(seen.get(0).tools())).contains("ext_tool");
        assertThat(seen.get(0).systemPrompt()).doesNotContain("null");
    }

    @Test
    void suggestTitle_neverConsultsTheExtension() {
        service = newService(toolExecutor, anonymization, fakeExtension);
        behavior = r -> new DelegatedAiRunner.RunResult("Weak TLS", "m", AiTokenUsage.NONE, List.of());

        assertThat(service.suggestTitle(titleRequest(), auth).isSuccess()).isTrue();

        assertThat(runnerCalls).isEqualTo(1);
        assertThat(seen.get(0).tools()).isEmpty();
        assertThat(seen.get(0).systemPrompt()).doesNotContain(EXT_CLAUSE);
        assertThat(extContexts).isEmpty();
    }

    @Test
    void nonDelegatedProvider_neverConsultsTheExtension() {
        service = newService(toolExecutor, anonymization, fakeExtension);
        AiProviderConfig plain = AiProviderConfig.builder().id("p2").name("Plain")
                .providerType(AiProviderType.OPENAI).enabled(true).defaultModel("gpt").build();
        when(providers.findAll()).thenReturn(List.of(plain));
        when(chatClient.chat(any(), any(), eq("gpt"), any(), any(), any()))
                .thenReturn(new AiChatResponse("<p>plain</p>", null));

        assertThat(service.ask(askRequest(), auth).isSuccess()).isTrue();

        assertThat(extContexts).isEmpty();
        assertThat(runnerCalls).isZero();
    }

    @Test
    void extensionToolNotOffered_isRefusedWithoutCallingTheExtension() {
        service = newService(toolExecutor, anonymization, fakeExtension);
        extOffered = List.of();
        List<String> results = new ArrayList<>();
        behavior = r -> {
            results.add(r.maskedToolHandler().apply(new AiToolCall("c1", "ext_tool", "{\"path\":\"x\"}")));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(results).containsExactly(NOT_OFFERED);
        assertThat(extCalls).isEmpty();
        verify(toolExecutor, never()).execute(any(), any(), anyBoolean());
    }

    @Test
    void extensionToolArguments_areRestoredBeforeTheToolRuns() throws Exception {
        enableAnonymization();
        service = newService(toolExecutor, anonymization, fakeExtension);
        List<AiToolCall> scripted = new ArrayList<>();
        behavior = r -> {
            String placeholder = placeholderIn(r.maskedUserMessage());
            AiToolCall call = new AiToolCall("c1", "ext_tool", "{\"path\":\"" + placeholder
                    + "\",\"nested\":{\"list\":[\"at " + placeholder + "\",7]},\"flag\":true}");
            scripted.add(call);
            r.maskedToolHandler().apply(call);
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate("key " + RAW_SECRET).isSuccess()).isTrue();

        assertThat(seen.get(0).maskedUserMessage()).doesNotContain(RAW_SECRET);
        assertThat(extCalls).hasSize(1);
        com.fasterxml.jackson.databind.JsonNode args = new ObjectMapper().readTree(extCalls.get(0).getArgumentsJson());
        assertThat(args.path("path").asText()).isEqualTo(RAW_SECRET);
        assertThat(args.path("nested").path("list").get(0).asText()).isEqualTo("at " + RAW_SECRET);
        assertThat(args.path("nested").path("list").get(1).asInt()).isEqualTo(7);
        assertThat(args.path("flag").asBoolean()).isTrue();
        // the runner's own call object is left masked
        assertThat(scripted.get(0).getArgumentsJson()).doesNotContain(RAW_SECRET);
    }

    @Test
    void builtInToolArguments_areNotRestored() {
        enableAnonymization();
        WebToolService webTools = mock(WebToolService.class);
        when(webTools.search(anyString())).thenReturn("{\"results\":[]}");
        AiToolExecutor realExecutor = new AiToolExecutor(mock(VulnerabilityRepository.class),
                mock(ApplicationRepository.class), mock(AssessmentTypeRepository.class), webTools, new ObjectMapper());
        service = newService(realExecutor, anonymization, fakeExtension);
        template.setAllowWebAccess(true);
        String[] placeholder = new String[1];
        behavior = r -> {
            placeholder[0] = placeholderIn(r.maskedUserMessage());
            r.maskedToolHandler().apply(new AiToolCall("c1", "web_search",
                    "{\"query\":\"" + placeholder[0] + "\"}"));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate("key " + RAW_SECRET).isSuccess()).isTrue();

        assertThat(placeholder[0]).isEqualTo("[[SECRET_1]]");
        verify(webTools).search("[[SECRET_1]]");
        verify(webTools, never()).search(RAW_SECRET);
    }

    @Test
    void extensionToolResult_isMaskedOnTheWayBack() {
        enableAnonymization();
        service = newService(toolExecutor, anonymization, fakeExtension);
        extAnswer = call -> "{\"content\":\"key " + RAW_SECRET + "\"}";
        List<String> handed = new ArrayList<>();
        behavior = r -> {
            handed.add(r.maskedToolHandler().apply(new AiToolCall("c1", "ext_tool", "{\"path\":\"a\"}")));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(handed).hasSize(1);
        assertThat(handed.get(0)).doesNotContain(RAW_SECRET).contains("[[SECRET_1]]");
    }

    @Test
    void restoredValueWithAQuote_keepsArgumentsValidJson() throws Exception {
        enableAnonymization();
        String withQuote = "say \"hi\" \\ there";
        AnonymizationService spied = spy(anonymization);
        doAnswer(inv -> "[[SECRET_9]]".equals(inv.getArgument(0)) ? withQuote : inv.callRealMethod())
                .when(spied).restore(anyString(), any());
        service = newService(toolExecutor, spied, fakeExtension);
        behavior = r -> {
            r.maskedToolHandler().apply(new AiToolCall("c1", "ext_tool", "{\"path\":\"[[SECRET_9]]\"}"));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(extCalls).hasSize(1);
        assertThat(new ObjectMapper().readTree(extCalls.get(0).getArgumentsJson()).path("path").asText())
                .isEqualTo(withQuote);
    }

    @Test
    void extensionToolArguments_thatAreNotJson_passThroughUnchanged() {
        enableAnonymization();
        service = newService(toolExecutor, anonymization, fakeExtension);
        behavior = r -> {
            r.maskedToolHandler().apply(new AiToolCall("c1", "ext_tool", "not json {"));
            return new DelegatedAiRunner.RunResult("<p>ok</p>", "m", AiTokenUsage.NONE, List.of());
        };

        assertThat(executeTemplate().isSuccess()).isTrue();

        assertThat(extCalls).hasSize(1);
        assertThat(extCalls.get(0).getArgumentsJson()).isEqualTo("not json {");
    }

    @Test
    void extensionToolCalls_countTowardTheCap() {
        service = newService(toolExecutor, anonymization, fakeExtension);
        when(toolExecutor.execute(any(), any(), anyBoolean())).thenReturn("{}");
        int[] completed = {0};
        behavior = r -> {
            for (int i = 0; i < 20; i++) {
                r.maskedToolHandler().apply(new AiToolCall("b" + i, "get_vulnerability", "{}"));
                completed[0]++;
            }
            for (int i = 0; i < 11; i++) {
                r.maskedToolHandler().apply(new AiToolCall("e" + i, "ext_tool", "{\"path\":\"p\"}"));
                completed[0]++;
            }
            return new DelegatedAiRunner.RunResult("<p>x</p>", "m", AiTokenUsage.NONE, List.of());
        };

        AiGenerationResponse response = executeTemplate();

        // 20 built-in and 10 extension calls are answered; the 31st call is refused
        assertThat(completed[0]).isEqualTo(30);
        assertThat(extCalls).hasSize(10);
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).contains("allowed number of tool calls (30)");
    }
}
