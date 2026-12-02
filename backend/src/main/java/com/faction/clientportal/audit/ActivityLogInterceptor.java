package com.faction.clientportal.audit;

import com.faction.clientportal.security.ApiKeyAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes one activity log row for every successful write request, in one place, so that no write
 * endpoint — including ones added later — goes unlogged.
 *
 * <p>Before the handler runs, a write to a handler that is not excluded gets an
 * {@link ActivityContext} seeded with defaults: the verb from the HTTP method, the record type from
 * the controller's name, the record id from the path. {@link LogActivity} overrides the first two,
 * and the handler and its services can name the record through {@link ActivityContext#current()}.
 *
 * <p>After the request completes — and so after the action's own transaction has committed — the
 * row is written in a transaction of its own, only when the response is 2xx, no exception escaped,
 * and the handler did not {@linkplain ActivityContext#skip() skip} it (a dry run). An error the
 * exception handler turned into a response arrives here as its 4xx/5xx status with no exception,
 * and is skipped by the status.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ActivityLogInterceptor implements HandlerInterceptor {

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final UserActivityLogService activityLog;

    /** True when a {@code httpMethod} request to {@code handler} is recorded. */
    public static boolean logs(String httpMethod, Object handler) {
        return WRITE_METHODS.contains(httpMethod)
                && handler instanceof HandlerMethod method
                && !ActivityExclusions.isExcluded(method);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        try {
            if (request.getDispatcherType() == DispatcherType.REQUEST && logs(request.getMethod(), handler)) {
                request.setAttribute(ActivityContext.ATTRIBUTE, seed(request, (HandlerMethod) handler));
            }
        } catch (Exception e) {
            log.error("Could not start an activity log entry", e);
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        if (!(request.getAttribute(ActivityContext.ATTRIBUTE) instanceof ActivityContext context)) return;
        request.removeAttribute(ActivityContext.ATTRIBUTE);
        int status = response.getStatus();
        if (ex != null || status < 200 || status > 299 || context.skipped()) return;
        try {
            Object apiKeyId = request.getAttribute(ApiKeyAuthenticationFilter.API_KEY_ID_ATTRIBUTE);
            activityLog.record(context, SecurityContextHolder.getContext().getAuthentication(),
                    apiKeyId == null ? UserActivityLog.Via.WEB : UserActivityLog.Via.API_KEY,
                    apiKeyId == null ? null : apiKeyId.toString(),
                    ClientInfo.from(request).ipAddress());
        } catch (Exception e) {
            log.error("Could not record a change in the user activity log", e);
        }
    }

    private static ActivityContext seed(HttpServletRequest request, HandlerMethod handler) {
        LogActivity onMethod = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), LogActivity.class);
        LogActivity onClass = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), LogActivity.class);
        String verb = first(onMethod == null ? null : onMethod.verb(), onClass == null ? null : onClass.verb(),
                defaultVerb(request.getMethod()));
        return new ActivityContext(declaredType(handler), verb,
                idFromPath(request, onMethod == null ? null : onMethod.id()), onMethod == null ? null : onMethod.to(),
                onMethod == null ? null : onMethod.toRecord());
    }

    /** The record type a handler's rows start with: its {@link LogActivity} type, or the controller's name. */
    static String declaredType(HandlerMethod handler) {
        LogActivity onMethod = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), LogActivity.class);
        LogActivity onClass = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), LogActivity.class);
        return first(onMethod == null ? null : onMethod.type(), onClass == null ? null : onClass.type(),
                defaultType(handler.getBeanType()));
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    static String defaultVerb(String httpMethod) {
        return switch (httpMethod) {
            case "POST" -> "created";
            case "DELETE" -> "deleted";
            default -> "updated";
        };
    }

    /** {@code VulnerabilityCategoryController} → {@code vulnerability category}. */
    static String defaultType(Class<?> controller) {
        String name = controller.getSimpleName();
        if (name.endsWith("Controller")) name = name.substring(0, name.length() - "Controller".length());
        return String.join(" ", List.of(name.split("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")))
                .toLowerCase();
    }

    /** The path variable {@code named}, or else the last one named {@code id} or ending in {@code Id}. */
    @SuppressWarnings("unchecked")
    private static String idFromPath(HttpServletRequest request, String named) {
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(variables instanceof Map<?, ?> map)) return null;
        if (named != null && !named.isBlank()) return ((Map<String, String>) map).get(named);
        String id = null;
        for (Map.Entry<String, String> entry : ((Map<String, String>) map).entrySet()) {
            if (entry.getKey().equals("id") || entry.getKey().endsWith("Id")) id = entry.getValue();
        }
        return id;
    }
}
