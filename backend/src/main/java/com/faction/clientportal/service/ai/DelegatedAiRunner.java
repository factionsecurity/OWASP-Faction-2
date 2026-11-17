package com.faction.clientportal.service.ai;

import com.faction.clientportal.dto.TestAiProviderResponse;

import java.util.List;
import java.util.function.Function;

/**
 * Seam for AI providers that run the whole request themselves rather than through the
 * stock HTTP chat clients (own authentication, own tool loop, per-user state).
 *
 * <p>The open source edition ships {@link NoOpDelegatedAiRunner}, which offers no kinds;
 * an extension supplies a {@code @Primary} bean to enable some.
 */
public interface DelegatedAiRunner {

    /** A delegated provider the admin can choose, identified by {@code key}. */
    record Kind(String key, String label) {}

    /**
     * One request. The message and tool results are already anonymized; the handler
     * receives and returns masked text.
     */
    record RunRequest(String delegateKey, String username, String systemPrompt, String maskedUserMessage,
                      List<AiToolDefinition> tools, Function<AiToolCall, String> maskedToolHandler,
                      int maxToolCalls) {}

    record RunResult(String rawContent, String model, AiTokenUsage usage, List<AiChatMessage> transcript) {}

    /** The kinds this edition offers; empty in the open source edition. */
    List<Kind> kinds();

    /** @throws DelegatedAiActionRequiredException when the user must act before the call can succeed */
    RunResult run(RunRequest request);

    TestAiProviderResponse test(String delegateKey, String username);
}
