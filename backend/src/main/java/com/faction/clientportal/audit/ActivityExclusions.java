package com.faction.clientportal.audit;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

import java.util.Set;

/**
 * The write handlers the activity log leaves out. Everything else that accepts POST, PUT, PATCH or
 * DELETE is logged, annotated or not. A handler is left out only when it changes nothing (a search,
 * a preview, a probe, an editor lock), when another log already records it (sign-in, role changes,
 * AI requests), or when it is a step of an action that is logged as one row by another call.
 *
 * <p>{@code ActivityCoverageTest} holds a copy of the full set, so a new exclusion is a visible,
 * reviewed change, and it fails on an entry here that no longer names a handler.
 */
public final class ActivityExclusions {

    /**
     * Fully-qualified {@code Controller#method} names left out of the activity log. Qualified, so a
     * controller elsewhere (enterprise) with the same simple name never inherits an exclusion; an
     * enterprise handler excludes itself with {@code @LogActivity(exclude = true)} rather than here.
     */
    static final Set<String> LISTED = Set.of(
            // The user access log records these.
            "com.faction.clientportal.controller.v1.AuthController#login",
            "com.faction.clientportal.controller.v1.AuthController#logout",
            // The role-change log records these.
            "com.faction.clientportal.controller.v1.AssumeRoleController#assume",
            "com.faction.clientportal.controller.v1.AssumeRoleController#resume",
            // The AI request log records these; they store nothing.
            "com.faction.clientportal.controller.v1.AiActionsController#executePrompt",
            "com.faction.clientportal.controller.v1.AiActionsController#ask",
            "com.faction.clientportal.controller.v1.AiActionsController#suggestTitle",
            // Probes of unsaved settings.
            "com.faction.clientportal.controller.v1.AiProviderConfigController#testProvider",
            "com.faction.clientportal.controller.v1.EmailConfigController#test",
            // Dry runs, validation and lookups that write nothing.
            "com.faction.clientportal.controller.v1.AssessmentController#previewImport",
            "com.faction.clientportal.controller.v1.AssessmentController#validateFieldValues",
            "com.faction.clientportal.controller.v1.AssessmentController#checkConflicts",
            "com.faction.clientportal.controller.v1.AssessmentController#assessorAvailability",
            // In-memory editor locks for collaborative editing.
            "com.faction.clientportal.controller.v1.AssessmentController#acquireFieldLock",
            "com.faction.clientportal.controller.v1.AssessmentController#releaseFieldLock",
            "com.faction.clientportal.controller.v1.PeerReviewController#acquireFieldLock",
            "com.faction.clientportal.controller.v1.PeerReviewController#releaseFieldLock",
            // First two steps of a three-call upload; the confirm call attaches the file and is logged.
            "com.faction.clientportal.controller.v1.AssessmentController#prepareUpload",
            "com.faction.clientportal.controller.v1.AssessmentController#uploadContent",
            "com.faction.clientportal.controller.v1.NotebookController#prepareUpload",
            "com.faction.clientportal.controller.v1.NotebookController#uploadContent",
            "com.faction.clientportal.controller.v1.VulnerabilityController#prepareExceptionFile",
            "com.faction.clientportal.controller.v1.VulnerabilityController#uploadExceptionFileContent",
            // Read/unread toggles on the caller's own notifications.
            "com.faction.clientportal.controller.v1.NotificationController#markRead",
            "com.faction.clientportal.controller.v1.NotificationController#markAllRead",
            // Spring Boot's error page: accepts every method but only ever renders an error.
            "org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController#error",
            "org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController#errorHtml");

    private ActivityExclusions() {}

    /** True for {@code @LogActivity(exclude = true)} (method over class) and for the listed handlers. */
    public static boolean isExcluded(HandlerMethod handler) {
        LogActivity onMethod = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), LogActivity.class);
        if (onMethod != null && onMethod.exclude()) return true;
        if (onMethod == null) {
            LogActivity onClass = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), LogActivity.class);
            if (onClass != null && onClass.exclude()) return true;
        }
        return LISTED.contains(nameOf(handler));
    }

    /** {@code fully.qualified.Controller#method}, the form the exclusion list uses. */
    public static String nameOf(HandlerMethod handler) {
        return handler.getBeanType().getName() + "#" + handler.getMethod().getName();
    }
}
