package com.faction.clientportal.service.ai;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.Assessment;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** The open source edition wires the no-op extension, which offers no tools. */
@SpringBootTest
@ActiveProfiles("test")
class AiToolExtensionSeamTest extends TestContainersConfig {

    @Autowired private AiToolExtension aiToolExtension;

    @Test
    void noOp_isTheDefaultBean_andOffersNothing() {
        AiToolExtension.RunContext ctx = new AiToolExtension.RunContext(new Assessment(), "alice",
                new AiProviderConfig(), "t1", "EXECUTE_PROMPT", false);

        assertThat(aiToolExtension).isInstanceOf(NoOpAiToolExtension.class);
        assertThat(aiToolExtension.toolNames()).isEmpty();
        assertThat(aiToolExtension.definitions(ctx)).isEmpty();
        assertThat(aiToolExtension.systemPromptClause(ctx)).isEmpty();
        assertThat(aiToolExtension.execute(new AiToolCall("c1", "anything", "{}"), ctx))
                .isEqualTo("{\"error\":\"That tool is not available in this edition.\"}");
    }
}
