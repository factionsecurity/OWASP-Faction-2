package com.faction.clientportal.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Nightly removal of access log rows older than the configured retention. */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserAccessLogPurgeJob {

    private final UserAccessLogRepository repository;
    private final LogRetentionService logRetentionService;

    @Scheduled(cron = "0 0 3 * * ?")
    public void scheduledPurge() {
        try {
            purge();
        } catch (Exception e) {
            log.error("User access log purge failed", e);
        }
    }

    /** Returns how many rows were removed. */
    @Transactional
    public int purge() {
        int removed = repository.deleteByCreatedAtBefore(logRetentionService.cutoff());
        if (removed > 0) {
            log.info("Purged {} user access log rows past retention", removed);
        }
        return removed;
    }
}
