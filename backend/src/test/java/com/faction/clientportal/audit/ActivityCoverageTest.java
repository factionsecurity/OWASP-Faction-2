package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Un-annotated never means unlogged: every handler that accepts a write method is recorded by the
 * activity interceptor unless it is explicitly excluded, and the exclusions are exactly the reviewed
 * list below.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActivityCoverageTest extends TestContainersConfig {

    private static final Set<RequestMethod> WRITES =
            EnumSet.of(RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);

    /** Adding to this set is a reviewed change: each entry is a write handler that records nothing. */
    private static final Set<String> EXPECTED_EXCLUSIONS = Set.of(
            "AuthController#login",
            "AuthController#logout",
            "AssumeRoleController#assume",
            "AssumeRoleController#resume",
            "AiActionsController#executePrompt",
            "AiActionsController#ask",
            "AiActionsController#suggestTitle",
            "AiProviderConfigController#testProvider",
            "EmailConfigController#test",
            "AssessmentController#previewImport",
            "AssessmentController#validateFieldValues",
            "AssessmentController#checkConflicts",
            "AssessmentController#assessorAvailability",
            "AssessmentController#acquireFieldLock",
            "AssessmentController#releaseFieldLock",
            "PeerReviewController#acquireFieldLock",
            "PeerReviewController#releaseFieldLock",
            "AssessmentController#prepareUpload",
            "AssessmentController#uploadContent",
            "NotebookController#prepareUpload",
            "NotebookController#uploadContent",
            "VulnerabilityController#prepareExceptionFile",
            "VulnerabilityController#uploadExceptionFileContent",
            "NotificationController#markRead",
            "NotificationController#markAllRead",
            "BasicErrorController#error",
            "BasicErrorController#errorHtml");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void everyWriteHandlerIsLoggedOrExplicitlyExcluded() {
        Set<String> handlers = new TreeSet<>();
        Set<String> writeHandlers = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            handlers.add(ActivityExclusions.nameOf(handler));
            for (RequestMethod method : writeMethods(info)) {
                writeHandlers.add(ActivityExclusions.nameOf(handler));
                boolean logged = ActivityLogInterceptor.logs(method.name(), handler);
                boolean excluded = ActivityExclusions.isExcluded(handler);
                assertThat(logged ^ excluded)
                        .as("%s %s must be logged or explicitly excluded, not both",
                                method, ActivityExclusions.nameOf(handler))
                        .isTrue();
            }
        });

        assertThat(writeHandlers).hasSizeGreaterThan(150);
        assertThat(handlers).as("every listed exclusion names a handler that exists")
                .containsAll(ActivityExclusions.LISTED);
    }

    @Test
    void exclusionsAreOnlyTheListedOnes() {
        Set<String> excluded = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            if (ActivityExclusions.isExcluded(handler)) {
                excluded.add(ActivityExclusions.nameOf(handler));
            }
        });

        assertThat(excluded).isEqualTo(new TreeSet<>(EXPECTED_EXCLUSIONS));
    }

    /** The write methods a mapping accepts; a mapping that names no method accepts them all. */
    private static Set<RequestMethod> writeMethods(RequestMappingInfo info) {
        Set<RequestMethod> declared = info.getMethodsCondition().getMethods();
        if (declared.isEmpty()) return WRITES;
        Set<RequestMethod> writes = EnumSet.noneOf(RequestMethod.class);
        declared.stream().filter(WRITES::contains).forEach(writes::add);
        return writes;
    }
}
