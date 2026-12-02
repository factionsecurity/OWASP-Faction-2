package com.faction.clientportal.controller.v1;

import com.faction.clientportal.dto.OrganizationDashboardDto;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.OrganizationDashboardService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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
                    + "`organizationIds` (multi-valued) and `subOrganizationId`. Each count equals the total of "
                    + "`GET /vulnerabilities` with the matching `tracked`, `statusGroup`, `slaState`, "
                    + "`exceptionState` and `severities` filters.")
    public ResponseEntity<JsonApiResponse<OrganizationDashboardDto>> getSummary(
            @RequestParam(required = false) List<String> organizationIds,
            @RequestParam(required = false) String subOrganizationId,
            Authentication authentication) {
        return ResponseUtil.success("Organization dashboard retrieved successfully",
                organizationDashboardService.summary(organizationIds, subOrganizationId, authentication));
    }
}
