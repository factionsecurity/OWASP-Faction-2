package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.ActivityContext;
import com.faction.clientportal.audit.LogActivity;
import com.faction.clientportal.dto.SurveyImportRequest;
import com.faction.clientportal.dto.SurveyImportResultDto;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.ApplicationSurveyImportService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin import of old questionnaire answers into application surveys, one application per call
 * (used by the enterprise questionnaire import script). Guarded like survey template management:
 * {@code survey:edit}, plus {@code survey:create} when the import has to create the template.
 */
@RestController
@RequestMapping("/api/v1/application-surveys")
@RequiredArgsConstructor
@Tag(name = "Application Surveys", description = "Application survey endpoints")
@SecurityRequirement(name = "bearerAuth")
@LogActivity(type = "survey")
public class ApplicationSurveyImportController {

    private final ApplicationSurveyImportService importService;

    @PostMapping("/import")
    @LogActivity(verb = "imported")
    @RequiresPermission(Permission.SURVEY_TEMPLATES_EDIT)
    @Operation(summary = "Import one application's questionnaire answers into its survey (re-runnable)")
    public ResponseEntity<JsonApiResponse<SurveyImportResultDto>> importAnswers(
            @RequestBody SurveyImportRequest request,
            @RequestParam(defaultValue = "false") boolean dryRun,
            Authentication authentication) {
        if (dryRun) {
            // A dry run changes nothing, so it is not activity; the real import that follows is the row.
            ActivityContext.current().ifPresent(ActivityContext::skip);
        }
        SurveyImportResultDto result = importService.importAnswers(request, dryRun, authentication.getName(), authentication);
        if (!dryRun) {
            ActivityContext.current().ifPresent(activity -> {
                activity.record("survey", result.getSurveyId(),
                        request.getTemplateName() == null ? null : request.getTemplateName().trim());
                activity.context(result.getApplicationName());
            });
        }
        return ResponseUtil.success(dryRun ? "Survey import checked (dry run, nothing saved)" : "Survey imported", result);
    }
}
