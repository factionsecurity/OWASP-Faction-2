package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.LogActivity;
import com.faction.clientportal.dto.OrganizationDashboardConfigDto;
import com.faction.clientportal.dto.OrganizationDashboardDto;
import com.faction.clientportal.dto.UpdateOrganizationDashboardConfigRequest;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.OrganizationDashboardConfigService;
import com.faction.clientportal.service.OrganizationDashboardService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Organizational dashboard: tracked-vulnerability counts across the organizations the caller may
 * read. Row-level scope is applied in {@link OrganizationDashboardService}; the gate here only checks
 * that the caller holds an all / org / owned vulnerability read permission.
 */
@RestController
@RequestMapping("/api/v1/organization-dashboard")
@RequiredArgsConstructor
@Tag(name = "Organization Dashboard", description = "Tracked vulnerability counts per organization")
@SecurityRequirement(name = "bearerAuth")
public class OrganizationDashboardController {

    private final OrganizationDashboardService organizationDashboardService;
    private final OrganizationDashboardConfigService configService;

    @GetMapping("/summary")
    @RequiresPermission({
            Permission.VULNERABILITIES_READ_ALL,
            Permission.VULNERABILITIES_READ_ORG,
            Permission.VULNERABILITIES_READ_OWNED
    })
    @Operation(summary = "Organizational dashboard counts",
            description = "Counts of tracked vulnerabilities (the severity has an SLA in the finding's own "
                    + "workflow) the caller may read: total, open, closed, exceptions, within / outside SLA, "
                    + "active / expiring / expired exceptions, tracked findings per severity, and the untracked "
                    + "findings left out (`notCounted`, per severity, findings with no severity under `NONE`). Narrowed within the caller's scope by "
                    + "`organizationIds` (multi-valued), `subOrganizationId`, `assessmentTypeIds` and `applicationIds` (multi-valued), and an `openedFrom`/`openedTo` date-time range (ISO, inclusive) over when each finding was opened. `openSeverities` counts the open tracked findings per severity. Each count equals the total of "
                    + "`GET /vulnerabilities` with the matching `tracked`, `statusGroup`, `slaState`, "
                    + "`exceptionState`, `severities`, `assessmentTypeIds`, `applicationIds` and `openedFrom`/`openedTo` filters.")
    public ResponseEntity<JsonApiResponse<OrganizationDashboardDto>> getSummary(
            @RequestParam(required = false) List<String> organizationIds,
            @RequestParam(required = false) String subOrganizationId,
            @RequestParam(required = false) List<String> assessmentTypeIds,
            @RequestParam(required = false) List<String> applicationIds,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime openedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime openedTo,
            Authentication authentication) {
        return ResponseUtil.success("Organization dashboard retrieved successfully",
                organizationDashboardService.summary(new OrganizationDashboardService.Filters(organizationIds, subOrganizationId,
                        assessmentTypeIds, applicationIds, openedFrom, openedTo), authentication));
    }

    @GetMapping("/assessment-types")
    @RequiresPermission({
            Permission.VULNERABILITIES_READ_ALL,
            Permission.VULNERABILITIES_READ_ORG,
            Permission.VULNERABILITIES_READ_OWNED
    })
    @Operation(summary = "Assessment types with findings on the dashboard",
            description = "The ids of the assessment types that have at least one finding the dashboard would count "
                    + "within the caller's scope, narrowed by `organizationIds` (multi-valued) and `subOrganizationId`. "
                    + "Assessment type, application and date filters are not accepted: this only answers which types "
                    + "have data in the slice.")
    public ResponseEntity<JsonApiResponse<List<String>>> getAssessmentTypes(
            @RequestParam(required = false) List<String> organizationIds,
            @RequestParam(required = false) String subOrganizationId,
            Authentication authentication) {
        return ResponseUtil.success("Organization dashboard assessment types retrieved successfully",
                organizationDashboardService.assessmentTypeIds(organizationIds, subOrganizationId, authentication));
    }

    @GetMapping("/config")
    @RequiresPermission({
            Permission.VULNERABILITIES_READ_ALL,
            Permission.VULNERABILITIES_READ_ORG,
            Permission.VULNERABILITIES_READ_OWNED
    })
    @Operation(summary = "Organizational dashboard settings",
            description = "Whether the dashboard shows the Exceptions section and tile, whether it shows planned "
                    + "remediation, and whether exceptions override SLA tracking. Defaults apply until saved.")
    public ResponseEntity<JsonApiResponse<OrganizationDashboardConfigDto>> getConfig() {
        return ResponseUtil.success("Organization dashboard settings retrieved successfully", configService.get());
    }

    @PutMapping("/config")
    @PreAuthorize("hasAuthority('super_admin')")
    @LogActivity(type = "organizational dashboard settings")
    @Operation(summary = "Update organizational dashboard settings (Super Admin only)")
    public ResponseEntity<JsonApiResponse<OrganizationDashboardConfigDto>> updateConfig(
            @Valid @RequestBody UpdateOrganizationDashboardConfigRequest request,
            Authentication authentication) {
        return ResponseUtil.success("Organization dashboard settings updated",
                configService.update(request.toDto(), authentication));
    }
}
