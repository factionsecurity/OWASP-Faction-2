package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.LogActivity;
import com.faction.clientportal.dto.ApplicationSurveyDto;
import com.faction.clientportal.dto.UpdateApplicationSurveyRequest;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.ApplicationSurveyService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/applications/{applicationId}/surveys")
@RequiredArgsConstructor
@Tag(name = "Application Surveys", description = "Application survey endpoints")
@SecurityRequirement(name = "bearerAuth")
@LogActivity(type = "survey")
public class ApplicationSurveyController {

    private final ApplicationSurveyService service;

    @GetMapping
    @RequiresPermission({Permission.APPLICATIONS_READ_ALL, Permission.APPLICATIONS_READ_OWNED, Permission.APPLICATIONS_READ_ORG})
    @Operation(summary = "List an application's surveys")
    public ResponseEntity<JsonApiResponse<List<ApplicationSurveyDto>>> list(
            @PathVariable String applicationId,
            Authentication authentication) {
        return ResponseUtil.success("Application surveys retrieved successfully",
                service.getForApplication(applicationId, authentication));
    }

    @GetMapping("/{surveyId}")
    @RequiresPermission({Permission.APPLICATIONS_READ_ALL, Permission.APPLICATIONS_READ_OWNED, Permission.APPLICATIONS_READ_ORG})
    @Operation(summary = "Get one application survey with its responses")
    public ResponseEntity<JsonApiResponse<ApplicationSurveyDto>> get(
            @PathVariable String applicationId,
            @PathVariable String surveyId,
            Authentication authentication) {
        return ResponseUtil.success("Application survey retrieved successfully",
                service.get(applicationId, surveyId, authentication));
    }

    @PutMapping("/{surveyId}")
    @RequiresPermission({Permission.ASSESSMENTS_EDIT_ALL, Permission.ASSESSMENTS_EDIT_TEAM, Permission.ASSESSMENTS_EDIT_SELF, Permission.SURVEYS_COMPLETE})
    @Operation(summary = "Update survey responses")
    public ResponseEntity<JsonApiResponse<ApplicationSurveyDto>> update(
            @PathVariable String applicationId,
            @PathVariable String surveyId,
            @RequestBody UpdateApplicationSurveyRequest request,
            Authentication authentication) {
        return ResponseUtil.success("Application survey updated successfully",
                service.update(applicationId, surveyId, request, authentication.getName(), authentication));
    }

    @LogActivity(verb = "deleted")
    @DeleteMapping("/{surveyId}")
    @RequiresPermission({Permission.APPLICATIONS_EDIT_ALL, Permission.APPLICATIONS_EDIT_ORG})
    @Operation(summary = "Delete an application survey")
    public ResponseEntity<Void> delete(
            @PathVariable String applicationId,
            @PathVariable String surveyId,
            Authentication authentication) {
        service.delete(applicationId, surveyId, authentication);
        return ResponseEntity.noContent().build();
    }
}
