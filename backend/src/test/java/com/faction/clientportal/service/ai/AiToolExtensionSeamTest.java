package com.faction.clientportal.service.ai;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.Assessment;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The open source edition wires the no-op extension, which offers no tools. Another edition may replace it
 * with a primary bean of its own; this suite also runs there, so the wiring is asserted only when the no-op
 * is the sole extension, and the no-op's behavior is asserted on the no-op bean itself.
 */
@SpringBootTest
@ActiveProfiles("test")
class AiToolExtensionSeamTest extends TestContainersConfig {

    @Autowired private AiToolExtension aiToolExtension;
    @Autowired private NoOpAiToolExtension noOp;
    @Autowired private java.util.List<AiToolExtension> allExtensions;

    @Test
    void noOp_isTheDefaultBean_andOffersNothing() {
        AiToolExtension.RunContext ctx = new AiToolExtension.RunContext(new Assessment(), "alice",
                new AiProviderConfig(), "t1", "EXECUTE_PROMPT", false);

        if (allExtensions.size() == 1) {
            assertThat(aiToolExtension).isSameAs(noOp);
        }
        assertThat(noOp.toolNames()).isEmpty();
        assertThat(noOp.definitions(ctx)).isEmpty();
        assertThat(noOp.systemPromptClause(ctx)).isEmpty();
        assertThat(noOp.execute(new AiToolCall("c1", "anything", "{}"), ctx))
                .isEqualTo("{\"error\":\"That tool is not available in this edition.\"}");
    }
}
