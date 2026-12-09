package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.LogActivity;
import com.faction.clientportal.security.AuthenticatedOnly;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.dto.AddAssessmentSurveyRequest;
import com.faction.clientportal.dto.AssessmentSurveyRequestDto;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.service.ApplicationSurveyService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/assessments/{assessmentId}/surveys")
@RequiredArgsConstructor
@Tag(name = "Assessment Surveys", description = "Assessment survey request endpoints")
@SecurityRequirement(name = "bearerAuth")
@LogActivity(type = "survey")
public class AssessmentSurveyController {

    private final ApplicationSurveyService service;

    @GetMapping
    @AuthenticatedOnly
    @Operation(summary = "Get the survey requests of an assessment")
    public ResponseEntity<JsonApiResponse<List<AssessmentSurveyRequestDto>>> getByAssessment(
            @PathVariable String assessmentId,
            Authentication authentication) {
        return ResponseUtil.success("Assessment surveys retrieved successfully",
                service.getForAssessment(assessmentId, authentication));
    }

    @LogActivity(verb = "added")
    @PostMapping
    @RequiresPermission({Permission.ASSESSMENTS_EDIT_ALL, Permission.ASSESSMENTS_EDIT_TEAM, Permission.ASSESSMENTS_EDIT_SELF})
    @Operation(summary = "Request an application survey for an assessment")
    public ResponseEntity<JsonApiResponse<AssessmentSurveyRequestDto>> addToAssessment(
            @PathVariable String assessmentId,
            @Valid @RequestBody AddAssessmentSurveyRequest request,
            Authentication authentication) {
        return ResponseUtil.created("Assessment survey added successfully",
                service.assign(assessmentId, request.getTemplateId(), authentication.getName(), authentication));
    }

    @LogActivity(verb = "removed")
    @DeleteMapping("/{requestId}")
    @RequiresPermission({Permission.ASSESSMENTS_EDIT_ALL, Permission.ASSESSMENTS_EDIT_TEAM, Permission.ASSESSMENTS_EDIT_SELF})
    @Operation(summary = "Remove a survey request from an assessment")
    public ResponseEntity<Void> removeFromAssessment(
            @PathVariable String assessmentId,
            @PathVariable String requestId,
            Authentication authentication) {
        service.removeFromAssessment(assessmentId, requestId, authentication);
        return ResponseEntity.noContent().build();
    }
}
