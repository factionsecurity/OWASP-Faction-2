package com.faction.clientportal.service;

import com.faction.clientportal.dto.OrganizationDashboardConfigDto;
import com.faction.clientportal.model.OrganizationDashboardConfig;
import com.faction.clientportal.repository.OrganizationDashboardConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * The Organizational Dashboard's settings: one row, read by primary key. Reads fall back to the
 * defaults when there is no row, or when the table is not there yet (a database the migration has
 * not reached), so a settings read never breaks a dashboard or a vulnerability query.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrganizationDashboardConfigService {

    private static final OrganizationDashboardConfigDto DEFAULTS = toDto(
            OrganizationDashboardConfig.builder().build());

    private final OrganizationDashboardConfigRepository repository;
    /**
     * Provided lazily: the recalculation needs SlaService and the vulnerability repository, which
     * both read these settings, so a direct dependency would be a cycle.
     */
    private final ObjectProvider<ExceptionDueDateRecalculationService> exceptionDueDates;

    /** The settings, or the defaults when nothing is saved. Never throws on a data-access failure. */
    public OrganizationDashboardConfigDto get() {
        try {
            return repository.findById(OrganizationDashboardConfig.DEFAULT_ID)
                    .map(OrganizationDashboardConfigService::toDto)
                    .orElse(DEFAULTS);
        } catch (DataAccessException e) {
            log.warn("Organizational dashboard settings unavailable, using defaults: {}", e.getMessage());
            return DEFAULTS;
        }
    }

    /**
     * True when an exception does not change how a finding is tracked: "Exceptions override SLA
     * tracking" is off.
     */
    public boolean exceptionsTrackedAsOpen() {
        return !get().exceptionsOverrideSla();
    }

    /**
     * Saves the settings. Changing {@code exceptionsOverrideSla} recalculates the stored due dates
     * of every open finding under an exception before returning.
     */
    @Transactional
    public OrganizationDashboardConfigDto update(OrganizationDashboardConfigDto dto, Authentication auth) {
        OrganizationDashboardConfig config = repository.findById(OrganizationDashboardConfig.DEFAULT_ID)
                .orElseGet(() -> OrganizationDashboardConfig.builder()
                        .id(OrganizationDashboardConfig.DEFAULT_ID).build());
        boolean trackingChanged = config.isExceptionsOverrideSla() != dto.exceptionsOverrideSla();
        config.setShowExceptions(dto.showExceptions());
        config.setShowPlannedRemediation(dto.showPlannedRemediation());
        config.setExceptionsOverrideSla(dto.exceptionsOverrideSla());
        config.setUpdatedAt(LocalDateTime.now());
        config.setUpdatedBy(auth == null ? null : auth.getName());
        OrganizationDashboardConfig saved = repository.save(config);
        if (trackingChanged) {
            // Whether an exception extends the due date just changed: excepted findings' stored dates
            // follow it in this same transaction, reading the setting saved above.
            exceptionDueDates.getObject().recalculateExceptedFindings();
        }
        return toDto(saved);
    }

    private static OrganizationDashboardConfigDto toDto(OrganizationDashboardConfig config) {
        return new OrganizationDashboardConfigDto(config.isShowExceptions(),
                config.isShowPlannedRemediation(), config.isExceptionsOverrideSla());
    }
}
