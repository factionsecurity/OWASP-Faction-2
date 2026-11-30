package com.faction.clientportal.dto;

import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class AiProviderConfigDto {

    private static final String MASKED = "••••••••";

    private String id;
    private String name;
    private AiProviderType providerType;
    private String baseUrl;
    private String apiKey; // null when not set, MASKED when an encrypted value is stored
    private String apiVersion;
    private String delegateKey;
    private List<String> models;
    private String defaultModel;
    private boolean enabled;
    /** The admin's explicit default provider (at most one). */
    private boolean defaultProvider;

    public static AiProviderConfigDto fromEntity(AiProviderConfig config) {
        return AiProviderConfigDto.builder()
                .id(config.getId())
                .name(config.getName())
                .providerType(config.getProviderType())
                .baseUrl(config.getBaseUrl())
                .apiKey(config.getEncryptedApiKey() != null && !config.getEncryptedApiKey().isBlank()
                        ? MASKED : null)
                .apiVersion(config.getApiVersion())
                .delegateKey(config.getDelegateKey())
                .models(config.getModels())
                .defaultModel(config.getDefaultModel())
                .enabled(config.isEnabled())
                .defaultProvider(config.isDefaultProvider())
                .build();
    }
}
