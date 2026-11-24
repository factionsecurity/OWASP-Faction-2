package com.faction.clientportal.service.ai;

import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.Assessment;

import java.util.List;
import java.util.Set;

/**
 * Seam for an edition that adds its own tools to delegated AI runs. Consulted for custom prompts and
 * Ask AI on a delegated provider; never for suggested titles, never for non-delegated providers.
 *
 * <p>Arguments reach {@link #execute} with anonymization placeholders restored, so an extension's tools
 * must only send their arguments to systems that already hold the real values. Results are masked by
 * the caller before the provider sees them.
 *
 * <p>Tool names must not collide with the built-in tool names. Nothing filters a collision: the provider
 * is offered both definitions under the same name, and while the extension offers that name every call to
 * it is dispatched to the extension (with restored arguments), never to the built-in tool.
 *
 * <p>If {@link #definitions} throws or returns null, the run continues with no extension tools and no
 * clause; a null {@link #systemPromptClause} is treated as empty.
 *
 * <p>The open source edition ships {@link NoOpAiToolExtension}, which offers nothing; an extension
 * supplies a {@code @Primary} bean to add tools.
 */
public interface AiToolExtension {

    /**
     * action is the run's kind: "EXECUTE_PROMPT" or "ASK". promptTemplateId is null for "ASK".
     * webAccess is whether this run also offers web tools.
     */
    record RunContext(Assessment assessment, String username, AiProviderConfig provider,
                      String promptTemplateId, String action, boolean webAccess) {}

    /** Every tool name this extension can ever handle. */
    Set<String> toolNames();

    /** Tools to offer for this run; empty to offer none. All gating is the extension's own. */
    List<AiToolDefinition> definitions(RunContext ctx);

    /** Appended to the system prompt when definitions(ctx) is non-empty. */
    String systemPromptClause(RunContext ctx);

    /** Runs one call and returns an unmasked result. Must not throw. */
    String execute(AiToolCall call, RunContext ctx);
}
