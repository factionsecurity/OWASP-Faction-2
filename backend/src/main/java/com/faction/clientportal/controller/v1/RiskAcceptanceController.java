package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.LogActivity;
import com.faction.clientportal.dto.RiskAcceptanceDecisionRequest;
import com.faction.clientportal.dto.RiskAcceptanceRejectRequest;
import com.faction.clientportal.dto.RiskAcceptanceRequest;
import com.faction.clientportal.dto.VulnerabilityDto;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.RiskAcceptanceService;
import com.faction.clientportal.service.VulnerabilityService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@LogActivity(type = "vulnerability")
@RequestMapping("/api/v1/assessments/{assessmentId}/vulnerabilities/{id}/risk-acceptance")
@RequiredArgsConstructor
@Tag(name = "Risk acceptance", description = "App-owner risk acceptance requests and the security team's decisions")
@SecurityRequirement(name = "bearerAuth")
public class RiskAcceptanceController {

    private final RiskAcceptanceService riskAcceptanceService;
    private final VulnerabilityService vulnerabilityService;

    @LogActivity(verb = "requested risk acceptance on")
    @PostMapping
    @RequiresPermission({Permission.VULNERABILITIES_ACCEPT_RISK_OWNED, Permission.VULNERABILITIES_EDIT_ALL,
            Permission.VULNERABILITIES_EDIT_TEAM, Permission.VULNERABILITIES_EDIT_ASSESSMENT})
    @Operation(
        summary = "Request risk acceptance",
        description = "Proposes an exception for the finding: a justification and either an expiry date or "
                + "No expiry. The finding stays open and its SLA keeps running until the security team "
                + "decides. External callers need write access to the application.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Request recorded"),
            @ApiResponse(responseCode = "400", description = "Invalid expiry choice, already pending, "
                    + "already approved, or the finding is not open"),
            @ApiResponse(responseCode = "403", description = "No write access to the application"),
            @ApiResponse(responseCode = "404", description = "Assessment or vulnerability not found")
        }
    )
    public ResponseEntity<JsonApiResponse<VulnerabilityDto>> request(
            @PathVariable String assessmentId,
            @PathVariable String id,
            @Valid @RequestBody RiskAcceptanceRequest request,
            Authentication authentication) {
        riskAcceptanceService.request(assessmentId, id, request, authentication);
        return ResponseUtil.success("Risk acceptance requested",
                vulnerabilityService.getById(assessmentId, id, authentication));
    }

    @LogActivity(verb = "withdrew risk acceptance on")
    @DeleteMapping
    @RequiresPermission({Permission.VULNERABILITIES_ACCEPT_RISK_OWNED, Permission.VULNERABILITIES_EDIT_ALL,
            Permission.VULNERABILITIES_EDIT_TEAM, Permission.VULNERABILITIES_EDIT_ASSESSMENT})
    @Operation(
        summary = "Withdraw a risk acceptance request",
        description = "Restores the exception values the request replaced. Requester or internal exception "
                + "editors only. A no-op when nothing is pending.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Request withdrawn, or nothing was pending"),
            @ApiResponse(responseCode = "403", description = "Not the requester or an exception editor"),
            @ApiResponse(responseCode = "404", description = "Assessment or vulnerability not found")
        }
    )
    public ResponseEntity<JsonApiResponse<VulnerabilityDto>> withdraw(
            @PathVariable String assessmentId,
            @PathVariable String id,
            Authentication authentication) {
        riskAcceptanceService.withdraw(assessmentId, id, authentication);
        return ResponseUtil.success("Risk acceptance request withdrawn",
                vulnerabilityService.getById(assessmentId, id, authentication));
    }

    @LogActivity(verb = "approved risk acceptance on")
    @PostMapping("/approve")
    @RequiresPermission({Permission.VULNERABILITIES_EDIT_ALL, Permission.VULNERABILITIES_EDIT_TEAM,
            Permission.VULNERABILITIES_EDIT_ASSESSMENT})
    @Operation(
        summary = "Approve a pending risk acceptance request",
        description = "Optionally overrides the justification and the expiry choice, then sets the status to "
                + "Exception and the approval to Approved. Internal users only.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Request approved"),
            @ApiResponse(responseCode = "400", description = "Nothing pending, or an invalid expiry override"),
            @ApiResponse(responseCode = "403", description = "External user or missing permission"),
            @ApiResponse(responseCode = "404", description = "Assessment or vulnerability not found")
        }
    )
    public ResponseEntity<JsonApiResponse<VulnerabilityDto>> approve(
            @PathVariable String assessmentId,
            @PathVariable String id,
            @Valid @RequestBody(required = false) RiskAcceptanceDecisionRequest request,
            Authentication authentication) {
        riskAcceptanceService.approve(assessmentId, id, request, authentication);
        return ResponseUtil.success("Risk acceptance approved",
                vulnerabilityService.getById(assessmentId, id, authentication));
    }

    @LogActivity(verb = "rejected risk acceptance on")
    @PostMapping("/reject")
    @RequiresPermission({Permission.VULNERABILITIES_EDIT_ALL, Permission.VULNERABILITIES_EDIT_TEAM,
            Permission.VULNERABILITIES_EDIT_ASSESSMENT})
    @Operation(
        summary = "Reject a pending risk acceptance request",
        description = "Records the reason; the finding continues as a normal open finding. Internal users only.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Request rejected"),
            @ApiResponse(responseCode = "400", description = "Missing reason, or nothing pending"),
            @ApiResponse(responseCode = "403", description = "External user or missing permission"),
            @ApiResponse(responseCode = "404", description = "Assessment or vulnerability not found")
        }
    )
    public ResponseEntity<JsonApiResponse<VulnerabilityDto>> reject(
            @PathVariable String assessmentId,
            @PathVariable String id,
            @Valid @RequestBody RiskAcceptanceRejectRequest request,
            Authentication authentication) {
        riskAcceptanceService.reject(assessmentId, id, request, authentication);
        return ResponseUtil.success("Risk acceptance rejected",
                vulnerabilityService.getById(assessmentId, id, authentication));
    }

    @LogActivity(verb = "accepted the risk of")
    @PostMapping("/accept")
    @RequiresPermission({Permission.VULNERABILITIES_EDIT_ALL, Permission.VULNERABILITIES_EDIT_TEAM,
            Permission.VULNERABILITIES_EDIT_ASSESSMENT})
    @Operation(
        summary = "Accept the risk directly",
        description = "Final immediately: justification and either an expiry date or No expiry; sets the "
                + "status to Exception and the approval to Approved. Consumes a pending request. "
                + "Internal users only.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Risk accepted"),
            @ApiResponse(responseCode = "400", description = "Missing justification, invalid expiry choice, "
                    + "already approved, or the finding is not open"),
            @ApiResponse(responseCode = "403", description = "External user or missing permission"),
            @ApiResponse(responseCode = "404", description = "Assessment or vulnerability not found")
        }
    )
    public ResponseEntity<JsonApiResponse<VulnerabilityDto>> accept(
            @PathVariable String assessmentId,
            @PathVariable String id,
            @Valid @RequestBody RiskAcceptanceDecisionRequest request,
            Authentication authentication) {
        riskAcceptanceService.accept(assessmentId, id, request, authentication);
        return ResponseUtil.success("Risk accepted",
                vulnerabilityService.getById(assessmentId, id, authentication));
    }
}
