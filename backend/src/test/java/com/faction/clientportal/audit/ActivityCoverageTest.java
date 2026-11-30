package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import java.util.EnumSet;
import java.util.Map;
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
            "com.faction.clientportal.controller.v1.AuthController#login",
            "com.faction.clientportal.controller.v1.AuthController#logout",
            "com.faction.clientportal.controller.v1.AssumeRoleController#assume",
            "com.faction.clientportal.controller.v1.AssumeRoleController#resume",
            "com.faction.clientportal.controller.v1.AiActionsController#executePrompt",
            "com.faction.clientportal.controller.v1.AiActionsController#ask",
            "com.faction.clientportal.controller.v1.AiActionsController#suggestTitle",
            "com.faction.clientportal.controller.v1.AiProviderConfigController#testProvider",
            "com.faction.clientportal.controller.v1.EmailConfigController#test",
            "com.faction.clientportal.controller.v1.AssessmentController#previewImport",
            "com.faction.clientportal.controller.v1.AssessmentController#validateFieldValues",
            "com.faction.clientportal.controller.v1.AssessmentController#checkConflicts",
            "com.faction.clientportal.controller.v1.AssessmentController#assessorAvailability",
            "com.faction.clientportal.controller.v1.AssessmentController#acquireFieldLock",
            "com.faction.clientportal.controller.v1.AssessmentController#releaseFieldLock",
            "com.faction.clientportal.controller.v1.PeerReviewController#acquireFieldLock",
            "com.faction.clientportal.controller.v1.PeerReviewController#releaseFieldLock",
            "com.faction.clientportal.controller.v1.AssessmentController#prepareUpload",
            "com.faction.clientportal.controller.v1.AssessmentController#uploadContent",
            "com.faction.clientportal.controller.v1.NotebookController#prepareUpload",
            "com.faction.clientportal.controller.v1.NotebookController#uploadContent",
            "com.faction.clientportal.controller.v1.VulnerabilityController#prepareExceptionFile",
            "com.faction.clientportal.controller.v1.VulnerabilityController#uploadExceptionFileContent",
            "com.faction.clientportal.controller.v1.NotificationController#markRead",
            "com.faction.clientportal.controller.v1.NotificationController#markAllRead",
            "org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController#error",
            "org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController#errorHtml");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    private ActivityDescriptorRegistry registry;

    /**
     * Resolves every write mapping through the real handler mapping, exactly as a request would be,
     * and runs the activity interceptor found in the resulting chain: the activity interceptor must be in every chain, and
     * it must open an activity context for every handler that is not excluded — and for no other.
     */
    @Test
    void everyWriteHandlerIsLoggedOrExplicitlyExcluded() throws Exception {
        Set<String> handlers = new TreeSet<>();
        Set<String> writeHandlers = new TreeSet<>();
        Set<String> checked = new TreeSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = mapping.getValue();
            String name = ActivityExclusions.nameOf(handler);
            handlers.add(name);
            for (RequestMethod method : writeMethods(mapping.getKey())) {
                for (String pattern : mapping.getKey().getPatternValues()) {
                    writeHandlers.add(name);
                    MockHttpServletRequest request = requestFor(method, pattern, mapping.getKey());
                    HandlerExecutionChain chain = handlerMapping.getHandler(request);

                    assertThat(chain).as("%s %s resolves", method, pattern).isNotNull();
                    if (!(chain.getHandler() instanceof HandlerMethod resolved)
                            || !resolved.getMethod().equals(handler.getMethod())) {
                        // A more specific mapping wins for this concrete path; it is checked on its own.
                        continue;
                    }
                    HandlerInterceptor activity = chain.getInterceptorList().stream()
                            .filter(ActivityLogInterceptor.class::isInstance).findFirst().orElse(null);
                    assertThat(activity)
                            .as("%s %s (%s) runs through the activity interceptor", method, pattern, name)
                            .isNotNull();

                    checked.add(name);
                    activity.preHandle(request, new MockHttpServletResponse(), chain.getHandler());
                    boolean opened = request.getAttribute(ActivityContext.ATTRIBUTE) instanceof ActivityContext;
                    assertThat(opened)
                            .as("%s %s (%s) is logged unless excluded", method, pattern, name)
                            .isEqualTo(!ActivityExclusions.isExcluded(handler));
                }
            }
        }

        assertThat(writeHandlers).hasSizeGreaterThan(150);
        assertThat(checked).as("every write handler was reached by a request").isEqualTo(writeHandlers);
        assertThat(handlers).as("every listed exclusion names a handler that exists")
                .containsAll(ActivityExclusions.LISTED);
    }

    /** A request that matches {@code pattern}: every path variable filled in, the body type it consumes, the type it produces. */
    private static MockHttpServletRequest requestFor(RequestMethod method, String pattern, RequestMappingInfo info) {
        String path = pattern.replaceAll("\\{[^}]+}", "x").replace("/**", "/x").replace("/*", "/x");
        MockHttpServletRequest request = new MockHttpServletRequest(method.name(), path);
        request.setContentType(info.getConsumesCondition().getConsumableMediaTypes().stream()
                .findFirst().map(Object::toString).orElse(MediaType.APPLICATION_JSON_VALUE));
        info.getProducesCondition().getProducibleMediaTypes().stream().findFirst()
                .ifPresent(type -> request.addHeader("Accept", type.toString()));
        ServletRequestPathUtils.parseAndCache(request);
        return request;
    }

    @Test
    void exclusionsAreOnlyTheListedOnes() {
        Set<String> excluded = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            // Core's own: the paid edition, which runs this suite too, keeps its exclusions in
            // EnterpriseActivityCoverageTest.
            if (ActivityExclusions.isExcluded(handler)
                    && !handler.getBeanType().getName().startsWith("com.faction.clientportal.enterprise.")) {
                excluded.add(ActivityExclusions.nameOf(handler));
            }
        });

        assertThat(excluded).isEqualTo(new TreeSet<>(EXPECTED_EXCLUSIONS));
    }

    @Test
    void whatAHandlerNamesForItsSummaryExists() {
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            LogActivity declared = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), LogActivity.class);
            if (declared == null) return;
            String name = ActivityExclusions.nameOf(handler);
            // The path variable said to hold the record's id is in every path the handler serves...
            if (!declared.id().isBlank()) {
                info.getPatternValues().forEach(pattern -> assertThat(pattern)
                        .as("%s names its record by {%s}", name, declared.id()).contains("{" + declared.id() + "}"));
            }
            // ...and the field its summary ends on is one its record type shows.
            if (!declared.to().isBlank()) {
                String type = ActivityLogInterceptor.declaredType(handler);
                assertThat(registry.all().stream().filter(d -> d.recordType().equals(type))
                        .flatMap(d -> d.fieldLabels().stream()))
                        .as("%s ends its summary on a %s field \"%s\"", name, type, declared.to())
                        .contains(declared.to());
            }
        });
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
