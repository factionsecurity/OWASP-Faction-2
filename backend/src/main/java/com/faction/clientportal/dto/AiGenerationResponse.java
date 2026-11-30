package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Result of an AI generation. Failures are reported with success=false rather
 * than HTTP errors so the editor can show the message inline.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiGenerationResponse {
    private boolean success;
    /** Generated HTML fragment when success=true */
    private String content;
    /** Error description when success=false */
    private String message;
    /** Set when the user must act before the request can succeed (e.g. CONNECT_ACCOUNT); null otherwise */
    private String action;
    /** The delegated provider the {@link #action} applies to; set together with it */
    private String delegateKey;

    public static AiGenerationResponse ok(String content) {
        return AiGenerationResponse.builder().success(true).content(content).build();
    }

    public static AiGenerationResponse failure(String message) {
        return AiGenerationResponse.builder().success(false).message(message).build();
    }

    public static AiGenerationResponse actionRequired(String message, String action, String delegateKey) {
        return AiGenerationResponse.builder().success(false).message(message)
                .action(action).delegateKey(delegateKey).build();
    }
}
