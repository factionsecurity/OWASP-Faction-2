package com.faction.clientportal.service;

import com.faction.clientportal.audit.ActivityContext;
import com.faction.clientportal.dto.ApplicationImportPlanDto;
import com.faction.clientportal.dto.ApplicationImportResultDto;
import com.faction.clientportal.exception.ImportPlanChangedException;
import com.faction.clientportal.exception.ImportRefusedException;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.service.lifecycle.ApplicationLockCheck;
import com.faction.clientportal.service.lifecycle.ApplicationStatusHook;
import com.faction.clientportal.service.lifecycle.UnmatchedApplications;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.faction.clientportal.dto.SubOrganizationDto;
import com.faction.clientportal.model.AppOwner;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.model.FieldScope;
import com.faction.clientportal.model.FieldType;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Stakeholder;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.UserDefinedField;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.util.CsvReader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bulk application sync from a CSV upload.
 *
 * <p>Each row is an upsert: an existing application is matched by {@code appId} first and by
 * {@code name} second, and anything unmatched is inserted. Organizations and their divisions named
 * in a row are created on demand, so a spreadsheet can introduce structure the platform has never
 * seen without a separate setup pass.
 *
 * <p>A row that can't be applied is recorded with its line number and the run continues — a single
 * bad status or a missing name must not throw away the other 500 rows. Rows are applied as they
 * are read, so a failure partway through leaves the earlier rows written; the result says exactly
 * which lines to fix and re-upload.
 *
 * <p>The file may also be another system's export: an {@link ApplicationCsvFormat} that recognizes
 * its header rewrites it into the template's layout first, and the sync proceeds from there.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApplicationCsvImportService {

    private final ApplicationRepository applicationRepository;
    private final OrganizationRepository organizationRepository;
    private final SubOrganizationRepository subOrganizationRepository;
    private final SubOrganizationService subOrganizationService;
    private final EntityFieldConfigService entityFieldConfigService;
    private final UserRepository userRepository;
    private final ObjectProvider<ApplicationCsvFormat> formats;
    private final ObjectProvider<ApplicationStatusHook> statusHook;
    private final PlatformTransactionManager transactionManager;

    /** Optional: an overlay may mark applications read-only. Injected by setter so callers constructing the service by hand need not pass it. */
    private ObjectProvider<ApplicationLockCheck> lockCheck;

    @Autowired
    public void setLockCheck(ObjectProvider<ApplicationLockCheck> lockCheck) {
        this.lockCheck = lockCheck;
    }

    private ApplicationStatusHook hook() {
        return statusHook == null ? null : statusHook.getIfAvailable();
    }

    /**
     * Whether a row must leave this existing application alone: it is read-only, the status hook does
     * not let the import update it ({@link ApplicationStatusHook#csvUpdatesLocked}), and the row is
     * neither a restore nor a status change away from {@link ApplicationStatus#DECOMMISSIONED} (the
     * only writes a read-only application otherwise takes from a sync). Such a row is skipped with a
     * warning.
     */
    private boolean leftAlone(Application existing, Lifecycle lifecycle) {
        ApplicationLockCheck check = lockCheck == null ? null : lockCheck.getIfAvailable();
        if (check == null || existing.getId() == null || !check.isLocked(existing.getId())) {
            return false;
        }
        ApplicationStatusHook hook = hook();
        if (hook != null && hook.csvUpdatesLocked(existing)) {
            return false;
        }
        boolean restores = lifecycle.kind() == Kind.RESTORE;
        boolean leavesDecommissioned = lifecycle.kind() == Kind.STATUS
                && existing.getStatus() == ApplicationStatus.DECOMMISSIONED
                && lifecycle.to() != ApplicationStatus.DECOMMISSIONED;
        return !restores && !leavesDecommissioned;
    }

    static String readOnlyWarning(Application existing) {
        return existing.getName() + ": read-only application; row not applied";
    }

    /** Header of the downloadable template, and the columns a row may set. */
    static final List<String> COLUMNS = List.of(
            "appId", "name", "description", "organization", "subOrganization", "status",
            "region", "applicationType", "assessmentFrequency", "ownerName", "ownerEmail",
            "technologies", "urls", "stakeholders", "remediationOwner");

    /**
     * A cell holding several entries separates them with ';', and the parts within one entry with
     * '|' — neither of which needs the field itself quoted, so the file stays readable in a
     * spreadsheet editor. A list cell replaces the whole list: the cell is the list, not an
     * addition to it.
     */
    private static final String LIST_SEPARATOR = ";";
    private static final String PART_SEPARATOR = "\\|";

    /** Guardrail on an accidental upload of something enormous. */
    private static final int MAX_ROWS = 10_000;

    private static final String TEMPLATE_EXAMPLE =
            "APP-001,Example Checkout,Customer facing checkout,Acme,Payments,PRODUCTION,"
            + "Global,Web Application,Yearly,Jane Doe,jane.doe@example.com,"
            + "\"Java;React;PostgreSQL\","
            + "\"https://checkout.example.com|Production Site;https://staging.checkout.example.com|Staging\","
            + "\"Jane Doe|jane.doe@example.com|Product Owner;Sam Lee|sam.lee@example.com|Security Champion\","
            + "security.lead@example.com";

    /**
     * The CSV users download to fill in. It carries one example row rather than a bare header, so
     * the accepted shape of every column — including the status and organization names — is
     * visible without reading documentation.
     */
    public String template() {
        return String.join(",", COLUMNS) + "\n" + TEMPLATE_EXAMPLE + "\n";
    }

    public ApplicationImportResultDto importCsv(MultipartFile file, String userId) throws IOException {
        return importCsv(file, userId, null, null);
    }

    /** An upload read, its format detected and its rows translated into the template's layout. */
    private record Parsed(List<List<String>> rows, List<List<String>> templateRows,
                          ApplicationCsvFormat format) {
    }

    private Parsed parse(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("No CSV file was uploaded");
        }
        List<List<String>> rows;
        try (java.io.InputStream in = file.getInputStream()) {
            rows = CsvReader.read(in);
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("The uploaded file is empty");
        }

        if (rows.size() - 1 > MAX_ROWS) {
            throw new IllegalArgumentException(
                    "Too many rows: " + (rows.size() - 1) + " (the limit is " + MAX_ROWS + ")");
        }

        ApplicationCsvFormat format = detectFormat(rows.get(0));
        return new Parsed(rows, format == null ? rows : format.toTemplate(rows), format);
    }

    public ApplicationImportResultDto importCsv(MultipartFile file, String userId,
                                                Authentication authentication,
                                                String fingerprint) throws IOException {
        return importCsv(file, userId, authentication, fingerprint, false);
    }

    /**
     * @param acknowledgeRetired the uploader's acknowledgement, passed through to
     *                           {@link ApplicationStatusHook#csvUnmatched}
     */
    public ApplicationImportResultDto importCsv(MultipartFile file, String userId,
                                                Authentication authentication,
                                                String fingerprint, boolean acknowledgeRetired) throws IOException {
        Parsed parsed = parse(file);
        ApplicationCsvFormat format = parsed.format();
        List<List<String>> rows = parsed.templateRows();

        // Status changes the uploader must have confirmed. Only a hook can ask for any, so without
        // one the plan is not even computed.
        List<ApplicationImportPlanDto.Decommission> unmatched = List.of();
        if (hook() != null) {
            Planned planned = plan(rows, format, authentication, acknowledgeRetired);
            ApplicationImportPlanDto plan = planned.plan();
            // Checked before anything is written, custom fields included.
            if (plan.getRefusal() != null) {
                throw new ImportRefusedException(plan.getRefusal().message());
            }
            unmatched = planned.unmatched();
            if (!plan.getDecommissions().isEmpty()) {
                requireDecommissionPermission(authentication);
                if (fingerprint == null || !fingerprint.equals(plan.getFingerprint())) {
                    throw new ImportPlanChangedException(
                            "The file would now change application statuses differently from the "
                                    + "preview that was confirmed. Preview it again.");
                }
            }
        }

        List<UserDefinedField> fieldDefinitions;
        if (format != null) {
            fieldDefinitions = entityFieldConfigService.ensureFields(
                    FieldScope.APPLICATION, format.customFields(), userId);
        } else {
            fieldDefinitions = entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION);
        }

        Map<String, UserDefinedField> openFields = new LinkedHashMap<>();
        if (format != null && !format.openDropdowns().isEmpty()) {
            openFields = resolveOpenDropdowns(format, userId);
            fieldDefinitions = entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION);
        }

        Sheet sheet = readHeader(rows.get(0), fieldDefinitions, format, openFields);
        Map<String, Integer> columns = sheet.columns();
        List<List<String>> dataRows = rows.subList(1, rows.size());

        ApplicationImportResultDto result = ApplicationImportResultDto.builder()
                .processed(dataRows.size())
                .format(format == null ? null : format.name())
                .build();

        Map<String, Integer> matched = new HashMap<>();
        List<Identity> identities = new ArrayList<>();
        for (int i = 0; i < dataRows.size(); i++) {
            List<String> row = dataRows.get(i);
            int line = i + 2; // 1-based, and the header is line 1
            try {
                applyRow(row, sheet, line, result, userId, authentication, matched, identities);
            } catch (IllegalArgumentException e) {
                result.setFailed(result.getFailed() + 1);
                result.addError(ApplicationImportResultDto.RowError.builder()
                        .line(line)
                        .identifier(rowIdentifier(row, columns))
                        .message(e.getMessage())
                        .build());
            } catch (RuntimeException e) {
                // A hook's refusal (an AccessDeniedException, say) fails this row, which its
                // transaction has rolled back, and the rest of the file is still applied.
                result.setFailed(result.getFailed() + 1);
                result.addError(ApplicationImportResultDto.RowError.builder()
                        .line(line)
                        .identifier(rowIdentifier(row, columns))
                        .message(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                        .build());
            }
        }

        // Existing applications no row matched, which the hook named; after every row, so a row
        // failing above never leaves one of these half done.
        for (ApplicationImportPlanDto.Decommission entry : unmatched) {
            retireUnmatched(entry, authentication, result);
        }

        log.info("CSV application sync by {}: {} created, {} updated, {} retired, {} skipped, {} failed",
                userId, result.getCreated(), result.getUpdated(), result.getRetired(), result.getSkipped(),
                result.getFailed());
        // One row for the sync, saying how many applications it wrote rather than naming one.
        ActivityContext.whenLogged(activity -> activity.count(
                result.getCreated() + result.getUpdated() + result.getRetired()));
        return result;
    }

    // ── Preview ──────────────────────────────────────────────────────────────

    /**
     * What {@link #importCsv} would do with this file, without writing anything: no custom fields,
     * organizations, accounts or applications are created or changed.
     */
    public ApplicationImportPlanDto preview(MultipartFile file) throws IOException {
        return preview(file, null, false);
    }

    /** As {@link #preview(MultipartFile)}, passing the uploader and acknowledgement to the hook. */
    public ApplicationImportPlanDto preview(MultipartFile file, Authentication authentication,
                                            boolean acknowledgeRetired) throws IOException {
        Parsed parsed = parse(file);
        return plan(parsed.templateRows(), parsed.format(), authentication, acknowledgeRetired).plan();
    }

    /** A plan, and which of its entries are applications no row matched (retired after the rows). */
    private record Planned(ApplicationImportPlanDto plan, List<ApplicationImportPlanDto.Decommission> unmatched) {
    }

    private Planned plan(List<List<String>> rows, ApplicationCsvFormat format,
                         Authentication authentication, boolean acknowledgeRetired) {
        Map<String, Integer> columns = headerIndex(rows.get(0));
        ApplicationStatusHook hook = hook();
        ApplicationImportPlanDto plan = new ApplicationImportPlanDto();
        List<ApplicationImportPlanDto.Decommission> entries = new ArrayList<>();
        List<List<String>> dataRows = rows.subList(1, rows.size());
        Map<String, Integer> matched = new LinkedHashMap<>();
        Set<String> namesToCreate = new LinkedHashSet<>();
        // The identity each earlier row leaves its application with, so a later row naming the
        // same one is caught even when the application doesn't exist yet.
        List<Identity> identities = new ArrayList<>();
        for (int i = 0; i < dataRows.size(); i++) {
            List<String> row = dataRows.get(i);
            try {
                String appId = value(row, columns, "appId");
                String name = value(row, columns, "name");
                if (name.isEmpty() && appId.isEmpty()) {
                    throw new IllegalArgumentException("Row has neither a name nor an appId");
                }
                Application existing = findExisting(appId, name);
                for (Identity earlier : identities) {
                    if (earlier.matches(appId, name)) {
                        throw alreadyMatched(earlier.line());
                    }
                }
                if (existing == null) {
                    if (name.isEmpty()) {
                        throw new IllegalArgumentException(
                                "A new application needs a name (appId '" + appId + "' matched nothing)");
                    }
                    if (format != null && !format.mayCreate(column -> value(row, columns, column))) {
                        plan.setSkipped(plan.getSkipped() + 1);
                    } else {
                        Lifecycle created = statusColumn(row, columns);
                        plan.setToCreate(plan.getToCreate() + 1);
                        namesToCreate.add(name);
                        identities.add(new Identity(name, appId, i + 2));
                        if (hook != null && created.kind() == Kind.STATUS
                                && created.to() == ApplicationStatus.DECOMMISSIONED
                                && hook.requiresConfirmation(null, created.to())) {
                            entries.add(new ApplicationImportPlanDto.Decommission("", name, appId,
                                    created.fileStatus(), "", DECOMMISSION, null));
                        }
                    }
                    continue;
                }
                claim(matched, existing, i + 2);
                identities.add(new Identity(name.isEmpty() ? existing.getName() : name,
                        appId.isEmpty() ? existing.getAppId() : appId, i + 2));
                Lifecycle lifecycle = lifecycle(existing, row, columns, format);
                if (leftAlone(existing, lifecycle)) {
                    plan.setSkipped(plan.getSkipped() + 1);
                    continue;
                }
                plan.setToUpdate(plan.getToUpdate() + 1);
                String action = confirmedAction(lifecycle, existing, hook);
                if (action != null) {
                    entries.add(new ApplicationImportPlanDto.Decommission(existing.getId(),
                            existing.getName(), existing.getAppId(), lifecycle.fileStatus(),
                            existing.getStatus() == null ? "" : existing.getStatus().name(), action, null));
                }
            } catch (IllegalArgumentException e) {
                plan.getErrors().add(ApplicationImportResultDto.RowError.builder()
                        .line(i + 2)
                        .identifier(rowIdentifier(row, columns))
                        .message(e.getMessage())
                        .build());
            }
        }
        List<ApplicationImportPlanDto.Decommission> unmatched = new ArrayList<>();
        if (hook != null) {
            UnmatchedApplications answer = hook.csvUnmatched(format == null ? null : format.name(),
                    Collections.unmodifiableSet(new LinkedHashSet<>(matched.keySet())),
                    Collections.unmodifiableSet(namesToCreate), !plan.getErrors().isEmpty(),
                    acknowledgeRetired, authentication);
            if (answer != null) {
                plan.setNote(answer.note());
                plan.setRefusal(refusal(answer.refusal()));
                unmatched = unmatchedEntries(answer, matched.keySet());
                entries.addAll(unmatched);
            }
        }
        plan.setDecommissions(entries);
        plan.setFingerprint(fingerprint(entries));
        return new Planned(plan, unmatched);
    }

    /**
     * The hook's unmatched applications as plan entries. An id that no longer exists, that a row
     * matched, or that is named twice is dropped, so only applications the rows leave untouched are retired.
     */
    private List<ApplicationImportPlanDto.Decommission> unmatchedEntries(UnmatchedApplications answer,
                                                                        Set<String> matchedIds) {
        List<ApplicationImportPlanDto.Decommission> out = new ArrayList<>();
        if (answer.decommission() == null) {
            return out;
        }
        Set<String> seen = new HashSet<>(matchedIds);
        for (UnmatchedApplications.Entry entry : answer.decommission()) {
            if (entry == null || entry.applicationId() == null || !seen.add(entry.applicationId())) {
                continue;
            }
            applicationRepository.findById(entry.applicationId()).ifPresent(a -> out.add(
                    new ApplicationImportPlanDto.Decommission(a.getId(), a.getName(), a.getAppId(),
                            entry.fileStatus(), a.getStatus() == null ? "" : a.getStatus().name(),
                            DECOMMISSION, entry.hint())));
        }
        return out;
    }

    private static ApplicationImportPlanDto.Refusal refusal(UnmatchedApplications.Refusal refusal) {
        if (refusal == null) {
            return null;
        }
        List<ApplicationImportPlanDto.Listed> listed = refusal.applications() == null ? List.of()
                : refusal.applications().stream()
                        .map(l -> new ApplicationImportPlanDto.Listed(l.applicationId(), l.name(), l.appId(),
                                l.organization()))
                        .toList();
        return new ApplicationImportPlanDto.Refusal(refusal.message(), refusal.overridable(), listed,
                refusal.overrideLabel());
    }

    /**
     * Retire one application the hook named, in its own transaction. A failure, or an application
     * deleted since the plan, is a result error naming it and counts as failed; the others still
     * run. A success counts as retired.
     */
    private void retireUnmatched(ApplicationImportPlanDto.Decommission entry, Authentication authentication,
                                 ApplicationImportResultDto result) {
        ApplicationStatusHook hook = hook();
        try {
            inTransaction(() -> {
                Application application = applicationRepository.findById(entry.applicationId())
                        .orElseThrow(() -> new IllegalArgumentException("Application no longer exists"));
                hook.csvDecommissionUnmatched(application, authentication);
                applicationRepository.save(application);
            });
            result.setRetired(result.getRetired() + 1);
        } catch (RuntimeException e) {
            result.setFailed(result.getFailed() + 1);
            result.addError(ApplicationImportResultDto.RowError.builder()
                    .line(0)
                    .identifier(entry.name())
                    .message(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                    .build());
        }
    }

    /**
     * A file may name an application once: a later row matching one an earlier row already
     * matched is an error, so what the preview computed from the stored state is what runs.
     */
    private static void claim(Map<String, Integer> matched, Application existing, int line) {
        Integer first = matched.putIfAbsent(existing.getId(), line);
        if (first != null) {
            throw alreadyMatched(first);
        }
    }

    private static IllegalArgumentException alreadyMatched(int line) {
        return new IllegalArgumentException("Application already matched by line " + line + " in this file");
    }

    /**
     * The name and appId an application has after an earlier row, matched the way
     * {@link #findExisting} matches: by appId, else by name when either side has no appId.
     */
    private record Identity(String name, String appId, int line) {
        boolean matches(String rowAppId, String rowName) {
            boolean hasAppId = appId != null && !appId.isBlank();
            if (!rowAppId.isEmpty() && hasAppId && rowAppId.equalsIgnoreCase(appId)) {
                return true;
            }
            return !rowName.isEmpty() && name != null && rowName.equalsIgnoreCase(name)
                    && (rowAppId.isEmpty() || !hasAppId);
        }
    }

    static final String DECOMMISSION = "DECOMMISSION";
    static final String RESTORE = "RESTORE";

    /** SHA-256 hex of the sorted {@code applicationId|action} lines. */
    static String fingerprint(List<ApplicationImportPlanDto.Decommission> entries) {
        String lines = entries.stream()
                .map(entry -> entry.applicationId() + "|" + entry.action()
                        + (entry.applicationId().isEmpty() ? "|" + entry.name() : ""))
                .sorted()
                .collect(Collectors.joining("\n"));
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(lines.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireDecommissionPermission(Authentication authentication) {
        boolean allowed = authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(authority -> "super_admin".equals(authority)
                        || Permission.APPLICATIONS_DECOMMISSION.getPermission().equals(authority));
        if (!allowed) {
            throw new AccessDeniedException(
                    "Changing application statuses this way needs the applications:decommission permission");
        }
    }

    // ── Status of an existing application ────────────────────────────────────

    private enum Kind { NONE, DECOMMISSION, RESTORE, STATUS }

    /** What a row does to an existing application's status; {@code to} only for {@link Kind#STATUS}. */
    private record Lifecycle(Kind kind, ApplicationStatus to, String fileStatus) {
    }

    private Lifecycle lifecycle(Application existing, List<String> row, Map<String, Integer> columns,
                                ApplicationCsvFormat format) {
        ApplicationStatusHook hook = hook();
        if (format != null && format.hasLifecycleRules()) {
            ApplicationCsvFormat.RowValues values = column -> value(row, columns, column);
            if (format.decommissions(values)) {
                if (hook == null || hook.csvRulesApply(existing)) {
                    return new Lifecycle(Kind.DECOMMISSION, null, format.statusLabel(values));
                }
            } else if (existing.getStatus() == ApplicationStatus.DECOMMISSIONED
                    && (hook == null || hook.csvMayRestore(existing))) {
                return new Lifecycle(Kind.RESTORE, null, format.statusLabel(values));
            }
        }
        return statusColumn(row, columns);
    }

    private Lifecycle statusColumn(List<String> row, Map<String, Integer> columns) {
        String raw = value(row, columns, "status");
        return raw.isEmpty() ? new Lifecycle(Kind.NONE, null, "")
                : new Lifecycle(Kind.STATUS, parseStatus(raw), raw);
    }

    /** The action the uploader must confirm for this row, or null when it needs none. */
    private static String confirmedAction(Lifecycle lifecycle, Application existing,
                                          ApplicationStatusHook hook) {
        if (hook == null) {
            return null;
        }
        ApplicationStatus from = existing.getStatus();
        switch (lifecycle.kind()) {
            case DECOMMISSION:
                return from != ApplicationStatus.DECOMMISSIONED
                        && hook.requiresConfirmation(from, ApplicationStatus.DECOMMISSIONED)
                        ? DECOMMISSION : null;
            case RESTORE:
                return hook.requiresConfirmation(ApplicationStatus.DECOMMISSIONED, null) ? RESTORE : null;
            case STATUS: {
                ApplicationStatus to = lifecycle.to();
                boolean touchesDecommissioned = from == ApplicationStatus.DECOMMISSIONED
                        || to == ApplicationStatus.DECOMMISSIONED;
                if (from != to && touchesDecommissioned && hook.requiresConfirmation(from, to)) {
                    return to == ApplicationStatus.DECOMMISSIONED ? DECOMMISSION : RESTORE;
                }
                return null;
            }
            default:
                return null;
        }
    }

    // ── One row ──────────────────────────────────────────────────────────────

    private void applyRow(List<String> row, Sheet sheet, int line,
                          ApplicationImportResultDto result, String userId,
                          Authentication authentication, Map<String, Integer> matched,
                          List<Identity> identities) {
        Map<String, Integer> columns = sheet.columns();
        ApplicationStatusHook hook = hook();
        String appId = value(row, columns, "appId");
        String name = value(row, columns, "name");
        if (name.isEmpty() && appId.isEmpty()) {
            throw new IllegalArgumentException("Row has neither a name nor an appId");
        }

        Application application = findExisting(appId, name);
        boolean creating = application == null;
        // The same duplicate rule as the plan, so what the preview showed is what runs.
        for (Identity earlier : identities) {
            if (earlier.matches(appId, name)) {
                throw alreadyMatched(earlier.line());
            }
        }
        if (!creating) {
            claim(matched, application, line);
            identities.add(new Identity(name.isEmpty() ? application.getName() : name,
                    appId.isEmpty() ? application.getAppId() : appId, line));
            if (leftAlone(application, lifecycle(application, row, columns, sheet.format()))) {
                result.setSkipped(result.getSkipped() + 1);
                result.addWarning(ApplicationImportResultDto.RowError.builder()
                        .line(line)
                        .identifier(rowIdentifier(row, columns))
                        .message(readOnlyWarning(application))
                        .build());
                return;
            }
        }
        if (creating) {
            if (name.isEmpty()) {
                throw new IllegalArgumentException(
                        "A new application needs a name (appId '" + appId + "' matched nothing)");
            }
            ApplicationCsvFormat.RowValues values = column -> value(row, columns, column);
            if (sheet.format() != null && !sheet.format().mayCreate(values)) {
                result.setSkipped(result.getSkipped() + 1);
                result.addWarning(ApplicationImportResultDto.RowError.builder()
                        .line(line)
                        .identifier(rowIdentifier(row, columns))
                        .message("Not created: status is \"" + sheet.format().statusLabel(values) + "\"")
                        .build());
                return;
            }
            application = Application.builder()
                    .name(name)
                    .createdBy(userId)
                    .createdAt(LocalDateTime.now())
                    .build();
        } else if (!name.isEmpty()) {
            application.setName(name);
        }

        // Decided up front so an unknown status fails the row before anything is created for it.
        Lifecycle lifecycle = creating ? statusColumn(row, columns)
                : lifecycle(application, row, columns, sheet.format());
        ApplicationStatus statusBefore = application.getStatus();
        if (creating) {
            // Registered before the save: a created row that fails still consumes its name, as in the plan.
            identities.add(new Identity(name, appId, line));
        }

        if (!appId.isEmpty()) {
            application.setAppId(appId);
        }

        // Only columns present in the file are touched: a sync file with three columns must not
        // blank out everything else on the applications it updates.
        setIfPresent(row, columns, "description", application::setDescription);
        setIfPresent(row, columns, "region", application::setRegion);
        setIfPresent(row, columns, "applicationType", application::setApplicationType);
        setIfPresent(row, columns, "assessmentFrequency", application::setAssessmentFrequency);
        setIfPresent(row, columns, "ownerName", application::setOwnerName);
        setIfPresent(row, columns, "ownerEmail", application::setOwnerEmail);
        applyAppOwner(row, columns, application);

        applyLists(row, columns, application);

        List<PendingOption> pendingOptions = new ArrayList<>();
        applyCustomFields(row, sheet, application, pendingOptions);

        applyOrganization(row, columns, application, result, userId);

        String provisionedOwnerId = sheet.format() == null ? null
                : sheet.format().provisionOwners(column -> value(row, columns, column), line, result);
        if (provisionedOwnerId != null) {
            application.setRemediationOwnerId(provisionedOwnerId);
        } else {
            applyRemediationOwner(row, sheet, line, application, result);
        }

        application.setLastUpdatedBy(userId);
        application.setUpdatedAt(LocalDateTime.now());
        // One transaction for the status hook and the save, so a hook that refuses leaves the row
        // unwritten. Options are persisted only now, so a row that failed above leaves none behind.
        final Application target = application;
        inTransaction(() -> {
            if (lifecycle.kind() == Kind.STATUS) {
                if (hook != null && statusBefore != lifecycle.to()) {
                    hook.beforeStatusChange(target, statusBefore, lifecycle.to(), authentication,
                            ApplicationStatusHook.StatusChangeSource.CSV_SYNC);
                }
                target.setStatus(lifecycle.to());
            }
            for (PendingOption pending : pendingOptions) {
                UserDefinedField stored = entityFieldConfigService.addDropdownOption(
                        FieldScope.APPLICATION, pending.field().getId(), pending.option(), userId);
                pending.field().setDropdownOptions(new ArrayList<>(stored.getDropdownOptions()));
            }
            // Before the save, like the status hook: a hook that keeps the application read-only
            // must decide first whether this row may write to it.
            if (hook != null && !creating) {
                hook.csvBeforeSave(target, authentication);
            }
            if (hook != null && lifecycle.kind() == Kind.DECOMMISSION) {
                hook.csvDecommission(target, authentication);
            } else if (hook != null && lifecycle.kind() == Kind.RESTORE) {
                hook.csvRestore(target, authentication);
            }
            Application saved = applicationRepository.save(target);
            if (hook != null) {
                hook.csvApplied(saved, sheet.format() == null ? null : sheet.format().name());
            }
        });

        if (creating) {
            result.setCreated(result.getCreated() + 1);
        } else {
            result.setUpdated(result.getUpdated() + 1);
        }
    }

    private void inTransaction(Runnable work) {
        if (transactionManager == null) {
            work.run();
            return;
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    /**
     * Technologies, URLs and stakeholders: multi-entry cells, each replacing the whole list when
     * the column is present and non-empty. An entry missing its required part (a URL, a
     * stakeholder name) is an error rather than a half-filled record.
     */
    private void applyLists(List<String> row, Map<String, Integer> columns, Application application) {
        if (columns.containsKey("technologies")) {
            List<String> technologies = entries(value(row, columns, "technologies"));
            if (!technologies.isEmpty()) {
                application.setTechnologies(new ArrayList<>(technologies));
            }
        }

        if (columns.containsKey("urls")) {
            List<String> cells = entries(value(row, columns, "urls"));
            if (!cells.isEmpty()) {
                List<ApplicationUrl> entries = new ArrayList<>();
                for (String cell : cells) {
                    String[] parts = cell.split(PART_SEPARATOR, -1);
                    String address = parts[0].trim();
                    if (address.isEmpty()) {
                        throw new IllegalArgumentException("URL entry '" + cell
                                + "' has no address; expected address or address|title");
                    }
                    String title = parts.length > 1 ? parts[1].trim() : null;
                    // The first entry in the cell is the primary; a missing title stays empty.
                    entries.add(new ApplicationUrl(address, title, entries.isEmpty()));
                }
                // The cell replaces the whole list; a bad entry fails the row and leaves the stored list as is.
                List<ApplicationUrl> urls = ApplicationUrls.normalize(entries, true, application.getUrls());
                application.setUrls(urls);
            }
        }

        if (columns.containsKey("stakeholders")) {
            List<String> cells = entries(value(row, columns, "stakeholders"));
            if (!cells.isEmpty()) {
                List<Stakeholder> stakeholders = new ArrayList<>();
                for (String cell : cells) {
                    String[] parts = cell.split(PART_SEPARATOR, -1);
                    String name = parts[0].trim();
                    if (name.isEmpty()) {
                        throw new IllegalArgumentException("Stakeholder entry '" + cell
                                + "' has no name; expected name|email|role");
                    }
                    stakeholders.add(Stakeholder.builder()
                            .name(name)
                            .email(parts.length > 1 ? parts[1].trim() : null)
                            .role(parts.length > 2 ? parts[2].trim() : null)
                            .build());
                }
                application.setStakeHolders(stakeholders);
            }
        }
    }

    /** Split a multi-entry cell, dropping the blanks a trailing ';' leaves behind. */
    private List<String> entries(String cell) {
        if (cell.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(cell.split(LIST_SEPARATOR))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .toList();
    }

    /**
     * appId wins over name: it is the stable identifier, while names get edited. A row whose appId
     * matches therefore updates that application — including renaming it — rather than colliding
     * with the platform-wide uniqueness of appIds.
     *
     * <p>The name is only a fallback. A row carrying an appId claims a same-named application only
     * if that application has no appId yet, so a new appId never takes over one already known by
     * another. Ambiguous matches fail the row instead of guessing.
     */
    private Application findExisting(String appId, String name) {
        if (!appId.isEmpty()) {
            List<Application> byAppId = applicationRepository.findAllByAppIdIgnoreCase(appId);
            if (byAppId.size() > 1) {
                throw new IllegalArgumentException(
                        "appId '" + appId + "' matches " + byAppId.size() + " applications");
            }
            if (byAppId.size() == 1) {
                return byAppId.get(0);
            }
        }
        if (name.isEmpty()) {
            return null;
        }
        List<Application> byName = applicationRepository.findAllByNameIgnoreCase(name).stream()
                .filter(app -> appId.isEmpty() || app.getAppId() == null || app.getAppId().isBlank())
                .toList();
        if (byName.size() > 1) {
            throw new IllegalArgumentException("Name '" + name + "' matches " + byName.size()
                    + " applications; add an appId to the row to pick one");
        }
        return byName.isEmpty() ? null : byName.get(0);
    }

    /**
     * Attach the row's organization and division, creating either if this is the first time it has
     * been named. A division without an organization has nothing to hang off, so that is an error
     * rather than a silently dropped value.
     */
    private void applyOrganization(List<String> row, Map<String, Integer> columns,
                                   Application application, ApplicationImportResultDto result,
                                   String userId) {
        String orgName = value(row, columns, "organization");
        String subName = value(row, columns, "subOrganization");

        if (orgName.isEmpty()) {
            if (!subName.isEmpty()) {
                throw new IllegalArgumentException(
                        "subOrganization '" + subName + "' needs an organization on the same row");
            }
            return;
        }

        Organization organization = organizationRepository.findByNameIgnoreCase(orgName)
                .orElseGet(() -> {
                    Organization created = organizationRepository.save(Organization.builder()
                            .name(orgName)
                            .description("Created by the application CSV import")
                            .build());
                    result.addCreatedOrganization(created.getName());
                    return created;
                });
        application.setOrganizationId(organization.getId());

        if (subName.isEmpty()) {
            // Moving between organizations invalidates a division belonging to the old one.
            application.setSubOrganizationId(null);
            return;
        }

        SubOrganization division = subOrganizationRepository
                .findByOrganizationIdAndNameIgnoreCase(organization.getId(), subName)
                .orElseGet(() -> {
                    SubOrganizationDto.Request request = new SubOrganizationDto.Request();
                    request.setName(subName);
                    request.setDescription("Created by the application CSV import");
                    String id = subOrganizationService
                            .create(organization.getId(), request, userId).getId();
                    result.addCreatedSubOrganization(organization.getName() + " / " + subName);
                    return subOrganizationRepository.findById(id).orElseThrow();
                });
        application.setSubOrganizationId(division.getId());
    }

    /**
     * Custom field columns: each non-empty cell sets that field; an empty one leaves it alone, unless the
     * format lists the field in {@link ApplicationCsvFormat#clearedWhenBlank()}, which removes the value. A dropdown value must be one of
     * the field's options — matched ignoring case and stored as the option is spelled — so a typo
     * fails the row instead of saving a value the edit form can't show. An open dropdown instead
     * stores the title-cased value and records it as a pending option for {@link #applyRow}.
     */
    private void applyCustomFields(List<String> row, Sheet sheet, Application application,
                                   List<PendingOption> pendingOptions) {
        Set<String> clearedWhenBlank = sheet.format() == null ? Set.of() : sheet.format().clearedWhenBlank().stream()
                .map(v -> v.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        for (Map.Entry<String, UserDefinedField> column : sheet.fieldColumns().entrySet()) {
            String raw = value(row, sheet.columns(), column.getKey());
            UserDefinedField field = column.getValue();
            if (raw.isEmpty()) {
                // A format may say a blank cell means "no value" for some fields; others are left alone.
                if (field.getVariableName() != null && application.getFieldValues() != null
                        && clearedWhenBlank.contains(field.getVariableName().toLowerCase(Locale.ROOT))) {
                    application.getFieldValues().remove(field.getId());
                }
                continue;
            }
            String value = raw;
            if (field.getFieldType() == FieldType.DROPDOWN) {
                List<String> options = field.getDropdownOptions() == null ? List.of() : field.getDropdownOptions();
                boolean open = sheet.openFieldIds().contains(field.getId());
                value = options.stream()
                        .filter(raw::equalsIgnoreCase)
                        .findFirst()
                        .orElse(null);
                if (value == null) {
                    if (!open) {
                        throw new IllegalArgumentException("'" + raw + "' is not an option for "
                                + field.getDisplayName() + ". Expected one of: " + String.join(", ", options));
                    }
                    value = titleCase(raw);
                    pendingOptions.add(new PendingOption(field, value));
                }
            }
            if (application.getFieldValues() == null) {
                application.setFieldValues(new HashMap<>());
            }
            application.getFieldValues().put(field.getId(), value);
        }
    }

    /** An option an open dropdown row introduced, saved with the row. */
    private record PendingOption(UserDefinedField field, String option) {
    }

    /** Trims, collapses whitespace and capitalizes each word: {@code "  gold   TIER "} is "Gold Tier". */
    static String titleCase(String value) {
        StringBuilder out = new StringBuilder();
        for (String word : value.trim().split("\\s+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT))
                    .append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }

    /**
     * Finds, creates or converts each dropdown the format declares open, keyed by the lower-case
     * column the format writes ({@code field:<declared variable>}).
     */
    private Map<String, UserDefinedField> resolveOpenDropdowns(ApplicationCsvFormat format, String userId) {
        Map<String, UserDefinedField> resolved = new LinkedHashMap<>();
        for (UserDefinedField declared : format.openDropdowns()) {
            List<UserDefinedField> definitions = entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION);
            UserDefinedField found = definitions.stream()
                    .filter(f -> f.getDisplayName() != null && declared.getDisplayName() != null
                            && f.getDisplayName().trim().equalsIgnoreCase(declared.getDisplayName().trim()))
                    .findFirst()
                    .or(() -> definitions.stream()
                            .filter(f -> f.getVariableName() != null
                                    && f.getVariableName().equalsIgnoreCase(declared.getVariableName()))
                            .findFirst())
                    .orElse(null);
            if (found == null) {
                found = entityFieldConfigService.ensureFields(FieldScope.APPLICATION, List.of(declared), userId)
                        .stream()
                        .filter(f -> f.getVariableName().equalsIgnoreCase(declared.getVariableName()))
                        .findFirst()
                        .orElseThrow();
            } else if (found.getFieldType() == FieldType.STRING) {
                found = convertTextToDropdown(found, userId);
            }
            resolved.put((ApplicationCsvFormat.FIELD_COLUMN_PREFIX + declared.getVariableName())
                    .toLowerCase(Locale.ROOT), found);
        }
        return resolved;
    }

    /** Turns a text field into a dropdown whose options are the title-cased values already stored. */
    private UserDefinedField convertTextToDropdown(UserDefinedField field, String userId) {
        List<Application> applications = applicationRepository.findAll();
        Map<String, String> optionByLowerCase = new LinkedHashMap<>();
        for (Application application : applications) {
            Object stored = application.getFieldValues() == null ? null : application.getFieldValues().get(field.getId());
            if (stored != null && !stored.toString().isBlank()) {
                optionByLowerCase.putIfAbsent(titleCase(stored.toString()).toLowerCase(Locale.ROOT),
                        titleCase(stored.toString()));
            }
        }
        UserDefinedField converted = entityFieldConfigService.convertToDropdown(
                FieldScope.APPLICATION, field.getId(), new ArrayList<>(optionByLowerCase.values()), userId);
        List<Application> changed = new ArrayList<>();
        for (Application application : applications) {
            Object stored = application.getFieldValues() == null ? null : application.getFieldValues().get(field.getId());
            if (stored != null && !stored.toString().isBlank()) {
                application.getFieldValues().put(field.getId(), titleCase(stored.toString()));
                changed.add(application);
            }
        }
        applicationRepository.saveAll(changed);
        return converted;
    }

    /**
     * The remediation owner is named by email, username or full name, and must be a live internal
     * user. One the file names but the platform can't pin down is a warning rather than a failed
     * row: the rest of the application is still worth syncing, and the owner can be set by hand.
     */
    private void applyRemediationOwner(List<String> row, Sheet sheet, int line, Application application,
                                       ApplicationImportResultDto result) {
        String owner = value(row, sheet.columns(), "remediationOwner");
        if (owner.isEmpty()) {
            return;
        }
        List<User> matches = sheet.owners().match(owner);
        if (matches.size() == 1) {
            application.setRemediationOwnerId(matches.get(0).getId());
            return;
        }
        result.addWarning(ApplicationImportResultDto.RowError.builder()
                .line(line)
                .identifier(rowIdentifier(row, sheet.columns()))
                .message(matches.isEmpty()
                        ? "Remediation owner '" + owner + "' matches no internal user; left unchanged"
                        : "Remediation owner '" + owner + "' matches " + matches.size()
                                + " internal users; left unchanged")
                .build());
    }

    private ApplicationStatus parseStatus(String status) {
        try {
            return ApplicationStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown status '" + status + "'. Expected one of: "
                    + Arrays.toString(ApplicationStatus.values()));
        }
    }

    // ── CSV reading ──────────────────────────────────────────────────────────

    /** The header as the rows are read against it: plain columns, custom field columns, owners. */
    private record Sheet(Map<String, Integer> columns, Map<String, UserDefinedField> fieldColumns,
                         RemediationOwners owners, ApplicationCsvFormat format,
                         Set<String> openFieldIds) {
    }

    /** Names of the alternate layouts this deployment accepts, for the upload dialog. */
    public List<String> availableFormats() {
        return formats.orderedStream()
                .filter(ApplicationCsvFormat::available)
                .map(ApplicationCsvFormat::name)
                .toList();
    }

    private ApplicationCsvFormat detectFormat(List<String> header) {
        List<String> trimmed = header.stream().map(String::trim).toList();
        return formats.orderedStream()
                .filter(ApplicationCsvFormat::available)
                .filter(format -> format.recognizes(trimmed))
                .findFirst()
                .orElse(null);
    }

    private Sheet readHeader(List<String> header, List<UserDefinedField> fieldDefinitions,
                             ApplicationCsvFormat format, Map<String, UserDefinedField> openFields) {
        Map<String, Integer> columns = headerIndex(header);

        Map<String, UserDefinedField> fieldColumns = new LinkedHashMap<>();
        List<String> unknownFields = new ArrayList<>();
        String prefix = ApplicationCsvFormat.FIELD_COLUMN_PREFIX;
        for (String column : columns.keySet()) {
            if (!column.startsWith(prefix)) {
                continue;
            }
            if (openFields.containsKey(column)) {
                fieldColumns.put(column, openFields.get(column));
                continue;
            }
            String variable = column.substring(prefix.length());
            fieldDefinitions.stream()
                    .filter(f -> f.getVariableName() != null && f.getVariableName().equalsIgnoreCase(variable))
                    .findFirst()
                    .ifPresentOrElse(f -> fieldColumns.put(column, f), () -> unknownFields.add(variable));
        }
        if (!unknownFields.isEmpty()) {
            throw new IllegalArgumentException("Unknown application custom field(s): "
                    + String.join(", ", unknownFields));
        }

        RemediationOwners owners = columns.containsKey("remediationowner")
                ? new RemediationOwners(userRepository.findAll())
                : new RemediationOwners(List.of());
        Set<String> openFieldIds = openFields.values().stream()
                .map(UserDefinedField::getId).collect(Collectors.toSet());
        return new Sheet(columns, fieldColumns, owners, format, openFieldIds);
    }

    private Map<String, Integer> headerIndex(List<String> header) {
        Map<String, Integer> columns = new LinkedHashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String key = header.get(i).trim();
            if (!key.isEmpty()) {
                // Matched case-insensitively: spreadsheet editors love to capitalize headers.
                columns.put(key.toLowerCase(Locale.ROOT), i);
            }
        }
        List<String> unknown = columns.keySet().stream()
                .filter(c -> !c.startsWith(ApplicationCsvFormat.FIELD_COLUMN_PREFIX))
                .filter(c -> COLUMNS.stream().noneMatch(known -> known.equalsIgnoreCase(c)))
                .toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown column(s): " + String.join(", ", unknown)
                    + ". Expected any of: " + String.join(", ", COLUMNS));
        }
        if (!columns.containsKey("name") && !columns.containsKey("appid")) {
            throw new IllegalArgumentException(
                    "The file needs a 'name' or 'appId' column to match applications on");
        }
        return columns;
    }

    private String value(List<String> row, Map<String, Integer> columns, String column) {
        Integer index = columns.get(column.toLowerCase(Locale.ROOT));
        if (index == null || index >= row.size() || row.get(index) == null) {
            return "";
        }
        return row.get(index).trim();
    }

    /** Applies a column only when the file actually has it — see the note in {@code applyRow}. */
    private void setIfPresent(List<String> row, Map<String, Integer> columns, String column,
                              java.util.function.Consumer<String> setter) {
        if (columns.containsKey(column.toLowerCase(Locale.ROOT))) {
            String value = value(row, columns, column);
            if (!value.isEmpty()) {
                setter.accept(value);
            }
        }
    }

    /**
     * The notification resolver and the app form read {@code appOwner} before the legacy
     * owner fields, so a non-empty owner cell must replace it too. A missing part is kept.
     */
    private void applyAppOwner(List<String> row, Map<String, Integer> columns, Application application) {
        String name = value(row, columns, "ownerName");
        String email = value(row, columns, "ownerEmail");
        if (name.isEmpty() && email.isEmpty()) {
            return;
        }
        AppOwner existing = application.getAppOwner();
        if (name.isEmpty() && existing != null) {
            name = existing.getFullName();
        }
        if (email.isEmpty() && existing != null) {
            email = existing.getEmail();
        }
        application.setAppOwner(new AppOwner(name, email));
    }

    private String rowIdentifier(List<String> row, Map<String, Integer> columns) {
        String name = value(row, columns, "name");
        return !name.isEmpty() ? name : value(row, columns, "appId");
    }

    /**
     * Live internal users keyed by email, username and full name, loaded once per upload rather
     * than queried per row. "Last, First" — how directory exports often write a person — is tried
     * as "First Last" when the cell matches nothing as written.
     */
    static final class RemediationOwners {

        private final Map<String, List<User>> byKey = new HashMap<>();

        RemediationOwners(List<User> users) {
            for (User user : users) {
                if (user.getDeletedAt() != null || !Boolean.TRUE.equals(user.getIsInternal())) {
                    continue;
                }
                add(user.getEmail(), user);
                add(user.getUsername(), user);
                add((nullToEmpty(user.getFirstName()) + " " + nullToEmpty(user.getLastName())), user);
            }
        }

        /** Everyone the cell could mean: exactly one is a match, none or several is not. */
        List<User> match(String cell) {
            List<User> found = byKey.getOrDefault(normalize(cell), List.of());
            int comma = cell.indexOf(',');
            if (found.isEmpty() && comma > 0) {
                String swapped = cell.substring(comma + 1) + " " + cell.substring(0, comma);
                found = byKey.getOrDefault(normalize(swapped), List.of());
            }
            return found;
        }

        private void add(String key, User user) {
            String normalized = normalize(key);
            if (normalized.isEmpty()) {
                return;
            }
            List<User> users = byKey.computeIfAbsent(normalized, k -> new ArrayList<>());
            if (users.stream().noneMatch(u -> u.getId().equals(user.getId()))) {
                users.add(user);
            }
        }

        private static String normalize(String value) {
            return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        }

        private static String nullToEmpty(String value) {
            return value == null ? "" : value;
        }
    }

}
