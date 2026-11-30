package com.faction.clientportal.service.ai;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/** The open source answer: no extra tools. An extension's {@code @Primary} bean replaces this. */
@Component
public class NoOpAiToolExtension implements AiToolExtension {

    @Override
    public Set<String> toolNames() {
        return Set.of();
    }

    @Override
    public List<AiToolDefinition> definitions(RunContext ctx) {
        return List.of();
    }

    @Override
    public String systemPromptClause(RunContext ctx) {
        return "";
    }

    @Override
    public String execute(AiToolCall call, RunContext ctx) {
        return "{\"error\":\"That tool is not available in this edition.\"}";
    }
}
