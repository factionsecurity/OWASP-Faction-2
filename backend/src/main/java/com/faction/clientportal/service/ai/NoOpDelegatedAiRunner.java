package com.faction.clientportal.service.ai;

import com.faction.clientportal.dto.TestAiProviderResponse;
import org.springframework.stereotype.Component;

import java.util.List;

/** The open source answer: no delegated providers exist. An extension's {@code @Primary} bean replaces this. */
@Component
public class NoOpDelegatedAiRunner implements DelegatedAiRunner {

    static final String UNAVAILABLE = "This AI provider is not available in this edition.";

    @Override
    public List<Kind> kinds() {
        return List.of();
    }

    @Override
    public RunResult run(RunRequest request) {
        throw new IllegalStateException(UNAVAILABLE);
    }

    @Override
    public TestAiProviderResponse test(String delegateKey, String username) {
        return TestAiProviderResponse.builder().success(false).message(UNAVAILABLE).build();
    }
}
