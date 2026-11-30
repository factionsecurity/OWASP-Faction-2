package com.faction.clientportal.service.ai;

import com.faction.clientportal.dto.AiProviderConfigDto;
import com.faction.clientportal.dto.SaveAiProviderConfigRequest;
import com.faction.clientportal.dto.TestAiProviderResponse;
import com.faction.clientportal.edition.EditionPolicy;
import com.faction.clientportal.edition.QuotaUsageService;
import com.faction.clientportal.event.UserDeletedEvent;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import com.faction.clientportal.repository.AiProviderConfigRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.AiProviderConfigService;
import com.faction.clientportal.service.ApiKeyService;
import com.faction.clientportal.service.EncryptionService;
import com.faction.clientportal.service.PasswordPolicyService;
import com.faction.clientportal.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Plain unit tests (no Spring context): a context with an extra runner bean would be one more
 * cached context holding database connections, and the shared test database cannot afford it.
 */
class DelegatedAiRunnerSeamTest {

    private static DelegatedAiRunner runnerWithKind() {
        return new DelegatedAiRunner() {
            @Override
            public List<Kind> kinds() {
                return List.of(new Kind("test-delegate", "Test"));
            }

            @Override
            public RunResult run(RunRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TestAiProviderResponse test(String delegateKey, String username) {
                return TestAiProviderResponse.builder().success(true).build();
            }
        };
    }

    @Test
    void createProvider_DelegatedWithKnownKey_IgnoresKeyModelsAndBaseUrl() {
        AiProviderConfigRepository repository = mock(AiProviderConfigRepository.class);
        when(repository.save(any(AiProviderConfig.class))).thenAnswer(inv -> inv.getArgument(0));
        EncryptionService encryption = mock(EncryptionService.class);
        AiProviderConfigService service = new AiProviderConfigService(repository, mock(EditionPolicy.class),
                mock(QuotaUsageService.class), encryption, new ObjectMapper(), runnerWithKind());

        SaveAiProviderConfigRequest request = new SaveAiProviderConfigRequest();
        request.setName("Delegated");
        request.setProviderType(AiProviderType.DELEGATED);
        request.setDelegateKey("test-delegate");
        request.setApiKey("sk-should-be-dropped");
        request.setModels(List.of("m1", "m2"));
        request.setDefaultModel("m1");
        request.setBaseUrl("https://example.invalid");

        AiProviderConfigDto dto = service.createProvider(request);

        assertThat(dto.getDelegateKey()).isEqualTo("test-delegate");
        assertThat(dto.getApiKey()).isNull();
        assertThat(dto.getBaseUrl()).isNull();
        assertThat(dto.getModels()).isEmpty();
        ArgumentCaptor<AiProviderConfig> saved = ArgumentCaptor.forClass(AiProviderConfig.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getEncryptedApiKey()).isNull();
        assertThat(saved.getValue().getDefaultModel()).isNull();
    }

    @Test
    void deleteUser_PublishesUserDeletedEvent() {
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        UserService userService = new UserService(mock(UserRepository.class), mock(PasswordEncoder.class),
                mock(PasswordPolicyService.class), mock(RoleRepository.class), mock(OrganizationRepository.class),
                mock(SubOrganizationRepository.class), mock(ApiKeyService.class), mock(EditionPolicy.class),
                mock(com.faction.clientportal.service.EffectiveUserService.class), publisher);

        userService.deleteUser("user-1");

        verify(publisher).publishEvent(new UserDeletedEvent("user-1"));
    }
}
