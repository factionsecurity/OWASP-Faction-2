package com.faction.clientportal.controller.v1;

import com.faction.clientportal.audit.CsvWriter;
import com.faction.clientportal.audit.LogRetentionService;
import com.faction.clientportal.audit.UserAccessLog;
import com.faction.clientportal.audit.UserAccessLogDto;
import com.faction.clientportal.audit.UserAccessLogService;
import com.faction.clientportal.dto.RetestActivitySummaryDto;
import com.faction.clientportal.dto.RoleAssumptionLogDto;
import com.faction.clientportal.service.AssumeRoleService;
import com.faction.clientportal.dto.RetestCompletionLogDto;
import com.faction.clientportal.dto.common.JsonApiResponse;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.security.RequiresPermission;
import com.faction.clientportal.service.RetestActivityLogService;
import com.faction.clientportal.util.ResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import com.faction.clientportal.util.PageableUtil;
import com.faction.clientportal.util.PageableUtil.SortField;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * Read access to audit logs.
 *
 * <p>The AI request log lives on the same {@code /logs} path but in
 * {@code AiRequestLogController}, because it is the one log type that is a paid feature —
 * keeping it here would mean the core could not be built without the enterprise module.
 */
@RestController
@RequestMapping("/api/v1/admin/logs")
@RequiredArgsConstructor
@Tag(name = "Audit Logs", description = "Audit logs of user actions")
public class AuditLogController {

    private final RetestActivityLogService retestActivityLogService;
    private final AssumeRoleService assumeRoleService;
    private final LogRetentionService logRetentionService;
    private final UserAccessLogService userAccessLogService;

    // ── Retest completions ────────────────────────────────────────────────────

    /** Columns the retest activity table can order by → the matching {@code Retest} property. */
    private static final Map<String, SortField> RETEST_SORTABLE_FIELDS = Map.of(
            "completedAt", SortField.value("closedDate"),
            "status", SortField.text("status"),
            "result", SortField.text("result"));

    private static final Sort RETEST_DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "closedDate");

    @GetMapping("/retests")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "List retest completions",
            description = "Retests verified in the given window — what was retested, the verdict, and who "
                    + "signed off. `from` and `to` are ISO dates (inclusive); they default to the last 7 "
                    + "days, which is the \"what did we complete this week\" case. `result` narrows to "
                    + "PASS or FAIL. Cancelled retests are not completions and never appear.")
    public ResponseEntity<JsonApiResponse<List<RetestCompletionLogDto>>> getRetestLog(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String result) {
        Pageable pageable = PageableUtil.of(page, Math.min(size, 100), sort,
                RETEST_DEFAULT_SORT, RETEST_SORTABLE_FIELDS);
        Page<RetestCompletionLogDto> log = retestActivityLogService.list(
                startOf(from, LocalDate.now().minusDays(6)), endOf(to, LocalDate.now()), result, pageable);
        return ResponseUtil.paginated("Retest completions retrieved", log);
    }

    @GetMapping("/retests/summary")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "Retest pass/fail totals",
            description = "How many retests passed and failed in the given window — the same window and "
                    + "defaults as the retest completion log, counted in the database rather than from a page.")
    public ResponseEntity<JsonApiResponse<RetestActivitySummaryDto>> getRetestSummary(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ResponseUtil.success("Retest totals retrieved", retestActivityLogService.summary(
                startOf(from, LocalDate.now().minusDays(6)), endOf(to, LocalDate.now())));
    }

    // ── Role assumptions ──────────────────────────────────────────────────────

    @GetMapping("/role-assumptions")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "List role assumptions",
            description = "Each time a super admin started viewing the app as another role (ASSUME, with the "
                    + "role, organization and sub-organization as named at the time) or went back to their "
                    + "own (RESUME), newest first.")
    public ResponseEntity<JsonApiResponse<List<RoleAssumptionLogDto>>> getRoleAssumptionLog(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ResponseUtil.paginated("Role assumptions retrieved",
                assumeRoleService.log(Math.max(page, 0), Math.clamp(size, 1, 100)));
    }

    // ── User access ───────────────────────────────────────────────────────────

    /** The most rows one CSV export returns. */
    private static final int ACCESS_EXPORT_LIMIT = 50_000;

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt");

    @GetMapping("/access")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "List sign-ins, failed sign-ins and sign-outs",
            description = "The user access log, newest first. `from` and `to` are ISO dates (UTC, "
                    + "inclusive) and both optional; `username` is a case-insensitive contains match; "
                    + "`event` is SIGN_IN, SIGN_IN_FAILED or SIGN_OUT.")
    public ResponseEntity<JsonApiResponse<List<UserAccessLogDto>>> getAccessLog(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) UserAccessLog.Event event) {
        Page<UserAccessLogDto> rows = userAccessLogService.find(optionalStart(from), optionalEnd(to), username,
                event, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100), NEWEST_FIRST))
                .map(UserAccessLogDto::from);
        return ResponseUtil.paginated("User access log retrieved", rows);
    }

    @GetMapping("/access/export")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "Export the user access log as CSV",
            description = "The same filters as the listing, newest first, capped at 50,000 rows.")
    public ResponseEntity<String> exportAccessLog(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) UserAccessLog.Event event) {
        StringBuilder csv = new StringBuilder(CsvWriter.row(
                "When", "User", "Event", "Method", "Failure reason", "IP address", "User agent")).append("\r\n");
        userAccessLogService.find(optionalStart(from), optionalEnd(to), username, event,
                        PageRequest.of(0, ACCESS_EXPORT_LIMIT, NEWEST_FIRST))
                .forEach(row -> csv.append(CsvWriter.row(
                        row.getCreatedAt() + "Z", row.getUsername(), row.getEvent().name(),
                        row.getMethod() == null ? null : row.getMethod().name(),
                        row.getFailureReason() == null ? null : row.getFailureReason().name(),
                        row.getIpAddress(), row.getUserAgent())).append("\r\n"));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"user-access-log.csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(csv.toString());
    }

    // ── Retention ─────────────────────────────────────────────────────────────

    /** The retention setting as the API shows it. */
    public record RetentionDto(int days, int minDays, int maxDays) {}

    /** Body of the retention update. */
    public record RetentionRequest(int days) {}

    private RetentionDto retention() {
        return new RetentionDto(logRetentionService.getDays(),
                LogRetentionService.MIN_DAYS, LogRetentionService.MAX_DAYS);
    }

    @GetMapping("/retention")
    @RequiresPermission(Permission.AUDIT_LOGS_READ)
    @Operation(summary = "Log retention",
            description = "How many days every log is kept before the nightly purge removes it, and the "
                    + "allowed range.")
    public ResponseEntity<JsonApiResponse<RetentionDto>> getRetention() {
        return ResponseUtil.success("Log retention retrieved", retention());
    }

    @PutMapping("/retention")
    @RequiresPermission(Permission.CONFIG_WRITE)
    @Operation(summary = "Change log retention",
            description = "Sets how many days logs are kept. Values outside the allowed range are rejected "
                    + "with 400 and the current value is left alone.")
    public ResponseEntity<JsonApiResponse<RetentionDto>> setRetention(@RequestBody RetentionRequest request) {
        logRetentionService.setDays(request.days());
        return ResponseUtil.success("Log retention updated", retention());
    }

    /** Start of the given ISO date, or null when it is absent or unparseable (no lower bound). */
    private static LocalDateTime optionalStart(String date) {
        LocalDate parsed = parse(date, null);
        return parsed == null ? null : parsed.atStartOfDay();
    }

    /** End of the given ISO date, inclusive, or null when it is absent or unparseable (no upper bound). */
    private static LocalDateTime optionalEnd(String date) {
        LocalDate parsed = parse(date, null);
        return parsed == null ? null : parsed.atTime(java.time.LocalTime.MAX);
    }

    /** Start of the given ISO date, or of {@code fallback} when it is absent or unparseable. */
    private static LocalDateTime startOf(String date, LocalDate fallback) {
        return parse(date, fallback).atStartOfDay();
    }

    /** End of the given ISO date — inclusive, so a same-day from/to covers that whole day. */
    private static LocalDateTime endOf(String date, LocalDate fallback) {
        return parse(date, fallback).atTime(java.time.LocalTime.MAX);
    }

    private static LocalDate parse(String date, LocalDate fallback) {
        if (date == null || date.isBlank()) return fallback;
        try {
            return LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            // A malformed date falls back to the default window rather than 400-ing a read-only
            // report — the window is shown on screen, so a wrong one is visible, not silent.
            return fallback;
        }
    }
}
