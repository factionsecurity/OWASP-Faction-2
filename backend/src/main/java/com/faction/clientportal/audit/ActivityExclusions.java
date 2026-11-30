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

    /** {@code Controller#method} names left out of the activity log. */
    static final Set<String> LISTED = Set.of(
            // The user access log records these.
            "AuthController#login",
            "AuthController#logout",
            // The role-change log records these.
            "AssumeRoleController#assume",
            "AssumeRoleController#resume",
            // The AI request log records these; they store nothing.
            "AiActionsController#executePrompt",
            "AiActionsController#ask",
            "AiActionsController#suggestTitle",
            // Probes of unsaved settings.
            "AiProviderConfigController#testProvider",
            "EmailConfigController#test",
            // Dry runs, validation and lookups that write nothing.
            "AssessmentController#previewImport",
            "AssessmentController#validateFieldValues",
            "AssessmentController#checkConflicts",
            "AssessmentController#assessorAvailability",
            // In-memory editor locks for collaborative editing.
            "AssessmentController#acquireFieldLock",
            "AssessmentController#releaseFieldLock",
            "PeerReviewController#acquireFieldLock",
            "PeerReviewController#releaseFieldLock",
            // First two steps of a three-call upload; the confirm call attaches the file and is logged.
            "AssessmentController#prepareUpload",
            "AssessmentController#uploadContent",
            "NotebookController#prepareUpload",
            "NotebookController#uploadContent",
            "VulnerabilityController#prepareExceptionFile",
            "VulnerabilityController#uploadExceptionFileContent",
            // Read/unread toggles on the caller's own notifications.
            "NotificationController#markRead",
            "NotificationController#markAllRead",
            // Spring Boot's error page: accepts every method but only ever renders an error.
            "BasicErrorController#error",
            "BasicErrorController#errorHtml");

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

    /** {@code Controller#method}, the form the exclusion list uses. */
    public static String nameOf(HandlerMethod handler) {
        return handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName();
    }
}
