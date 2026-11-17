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
        rows.add(AiProviderConfig.builder().id("copilot").name("Copilot").providerType(AiProviderType.DELEGATED)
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
        AiProviderConfigDto dto = service.makeDefault("copilot");
        assertThat(dto.isDefaultProvider()).isTrue();
        assertThat(row("copilot").orElseThrow().isDefaultProvider()).isTrue();
        assertThat(defaults()).isEqualTo(1);

        service.makeDefault("openai");
        assertThat(row("openai").orElseThrow().isDefaultProvider()).isTrue();
        assertThat(row("copilot").orElseThrow().isDefaultProvider()).isFalse();
        assertThat(defaults()).isEqualTo(1);

        // idempotent
        service.makeDefault("openai");
        assertThat(defaults()).isEqualTo(1);
    }

    @Test
    void makeDefault_LocksEveryProviderRow_SoConcurrentCallsCantLeaveTwoDefaults() {
        service.makeDefault("copilot");

        verify(repository).findAllForUpdate();
        verify(repository, never()).findAll();
    }

    @Test
    void makeDefault_RepairsSeveralDefaults() {
        row("openai").orElseThrow().setDefaultProvider(true);
        row("copilot").orElseThrow().setDefaultProvider(true);

        service.makeDefault("copilot");

        assertThat(defaults()).isEqualTo(1);
        assertThat(row("copilot").orElseThrow().isDefaultProvider()).isTrue();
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
        service.makeDefault("copilot");
        assertThat(service.clearDefault("copilot").isDefaultProvider()).isFalse();
        assertThat(defaults()).isZero();
        // clearing a provider that isn't the default changes nothing
        service.makeDefault("openai");
        service.clearDefault("copilot");
        assertThat(row("openai").orElseThrow().isDefaultProvider()).isTrue();
    }

    @Test
    void disablingTheDefault_ClearsIt() {
        service.makeDefault("copilot");
        SaveAiProviderConfigRequest disable = new SaveAiProviderConfigRequest();
        disable.setEnabled(false);

        AiProviderConfigDto dto = service.updateProvider("copilot", disable);

        assertThat(dto.isDefaultProvider()).isFalse();
        assertThat(defaults()).isZero();
    }

    @Test
    void newProviders_AreNotDefault() {
        assertThat(rows).noneMatch(AiProviderConfig::isDefaultProvider);
        assertThat(AiProviderConfig.builder().build().isDefaultProvider()).isFalse();
    }
}
