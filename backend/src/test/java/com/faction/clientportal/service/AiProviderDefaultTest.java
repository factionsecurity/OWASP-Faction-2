package com.faction.clientportal.service;

import com.faction.clientportal.dto.AiProviderConfigDto;
import com.faction.clientportal.dto.SaveAiProviderConfigRequest;
import com.faction.clientportal.dto.TestAiProviderResponse;
import com.faction.clientportal.edition.EditionPolicy;
import com.faction.clientportal.edition.QuotaUsageService;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import com.faction.clientportal.repository.AiProviderConfigRepository;
import com.faction.clientportal.service.ai.DelegatedAiRunner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The explicit default provider ("Make default"): at most one provider holds it. Plain unit test (no Spring
 * context): the repository is a mock over an in-memory list.
 */
class AiProviderDefaultTest {

    private final List<AiProviderConfig> rows = new ArrayList<>();
    private AiProviderConfigService service;
    private AiProviderConfigRepository repository;

    @BeforeEach
    void setUp() {
        repository = mock(AiProviderConfigRepository.class);
        when(repository.findAll()).thenAnswer(inv -> List.copyOf(rows));
        when(repository.findAllForUpdate()).thenAnswer(inv -> List.copyOf(rows));
        when(repository.findById(anyString())).thenAnswer(inv ->
                rows.stream().filter(r -> r.getId().equals(inv.getArgument(0))).findFirst());
        when(repository.save(any(AiProviderConfig.class))).thenAnswer(inv -> {
            AiProviderConfig c = inv.getArgument(0);
            rows.removeIf(r -> r.getId().equals(c.getId()));
            rows.add(c);
            return c;
        });
        DelegatedAiRunner runner = new DelegatedAiRunner() {
            @Override public List<Kind> kinds() { return List.of(new Kind("k", "K")); }
            @Override public RunResult run(RunRequest request) { throw new UnsupportedOperationException(); }
            @Override public TestAiProviderResponse test(String delegateKey, String username) { return null; }
        };
        service = new AiProviderConfigService(repository, mock(EditionPolicy.class), mock(QuotaUsageService.class),
                mock(EncryptionService.class), new ObjectMapper(), runner);
        rows.add(AiProviderConfig.builder().id("openai").name("OpenAI").providerType(AiProviderType.OPENAI)
                .enabled(true).models(new ArrayList<>(List.of("gpt"))).defaultModel("gpt").build());
        rows.add(AiProviderConfig.builder().id("delegated").name("Delegated").providerType(AiProviderType.DELEGATED)
                .delegateKey("k").enabled(true).models(new ArrayList<>()).build());
        rows.add(AiProviderConfig.builder().id("off").name("Off").providerType(AiProviderType.OPENAI)
                .enabled(false).models(new ArrayList<>()).build());
    }

    private Optional<AiProviderConfig> row(String id) {
        return rows.stream().filter(r -> r.getId().equals(id)).findFirst();
    }

    private long defaults() {
        return rows.stream().filter(AiProviderConfig::isDefaultProvider).count();
    }

    @Test
    void makeDefault_MarksOne_AndMovingItClearsThePrevious() {
        AiProviderConfigDto dto = service.makeDefault("delegated");
        assertThat(dto.isDefaultProvider()).isTrue();
        assertThat(row("delegated").orElseThrow().isDefaultProvider()).isTrue();
        assertThat(defaults()).isEqualTo(1);

        service.makeDefault("openai");
        assertThat(row("openai").orElseThrow().isDefaultProvider()).isTrue();
        assertThat(row("delegated").orElseThrow().isDefaultProvider()).isFalse();
        assertThat(defaults()).isEqualTo(1);

        // idempotent
        service.makeDefault("openai");
        assertThat(defaults()).isEqualTo(1);
    }

    @Test
    void makeDefault_LocksEveryProviderRow_SoConcurrentCallsCantLeaveTwoDefaults() {
        service.makeDefault("delegated");

        verify(repository).findAllForUpdate();
        verify(repository, never()).findAll();
    }

    @Test
    void makeDefault_RepairsSeveralDefaults() {
        row("openai").orElseThrow().setDefaultProvider(true);
        row("delegated").orElseThrow().setDefaultProvider(true);

        service.makeDefault("delegated");

        assertThat(defaults()).isEqualTo(1);
        assertThat(row("delegated").orElseThrow().isDefaultProvider()).isTrue();
    }

    @Test
    void makeDefault_DisabledProvider_IsRefused() {
        assertThatThrownBy(() -> service.makeDefault("off"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Enable the provider");
        assertThat(defaults()).isZero();
    }

    @Test
    void clearDefault_LeavesNoDefault() {
        service.makeDefault("delegated");
        assertThat(service.clearDefault("delegated").isDefaultProvider()).isFalse();
        assertThat(defaults()).isZero();
        // clearing a provider that isn't the default changes nothing
        service.makeDefault("openai");
        service.clearDefault("delegated");
        assertThat(row("openai").orElseThrow().isDefaultProvider()).isTrue();
    }

    @Test
    void disablingTheDefault_ClearsIt() {
        service.makeDefault("delegated");
        SaveAiProviderConfigRequest disable = new SaveAiProviderConfigRequest();
        disable.setEnabled(false);

        AiProviderConfigDto dto = service.updateProvider("delegated", disable);

        assertThat(dto.isDefaultProvider()).isFalse();
        assertThat(defaults()).isZero();
    }

    @Test
    void newProviders_AreNotDefault() {
        assertThat(rows).noneMatch(AiProviderConfig::isDefaultProvider);
        assertThat(AiProviderConfig.builder().build().isDefaultProvider()).isFalse();
    }

    // ---------------------------------------------------------------- base URL

    @Test
    void save_RejectsABaseUrlTheServerMustNotCall() {
        for (String bad : List.of("http://169.254.169.254/latest/meta-data", "file:///etc/passwd",
                "https://user:pw@example.com/v1", "https://example.com/v1?x=1", "http://metadata.google.internal")) {
            SaveAiProviderConfigRequest change = new SaveAiProviderConfigRequest();
            change.setBaseUrl(bad);
            assertThatThrownBy(() -> service.updateProvider("openai", change))
                    .as(bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Base URL");
        }
    }

    @Test
    void save_KeepsPrivateAndLoopbackHostsForSelfHostedModels() {
        for (String ok : List.of("http://localhost:11434/v1", "http://10.0.0.5:8000", "https://api.openai.com/v1",
                "http://ollama_host:11434/v1/", "http://[::1]:11434")) {
            SaveAiProviderConfigRequest change = new SaveAiProviderConfigRequest();
            change.setBaseUrl(ok);
            assertThat(service.updateProvider("openai", change).getBaseUrl()).as(ok).startsWith("http");
        }
    }

    @Test
    void test_RefusesAMetadataAddressWithoutCallingIt() {
        com.faction.clientportal.dto.TestAiProviderRequest request = new com.faction.clientportal.dto.TestAiProviderRequest();
        request.setProviderType(AiProviderType.OPENAI_COMPATIBLE);
        request.setBaseUrl("http://169.254.169.254/latest");

        TestAiProviderResponse response = service.testProvider(request, "admin");

        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getMessage()).contains("metadata");
    }
}
