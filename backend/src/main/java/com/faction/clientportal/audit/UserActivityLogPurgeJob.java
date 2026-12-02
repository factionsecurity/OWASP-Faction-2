package com.faction.clientportal.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Nightly removal of activity log rows older than the configured retention. */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserActivityLogPurgeJob {

    private final UserActivityLogRepository repository;
    private final LogRetentionService logRetentionService;

    @Scheduled(cron = "0 15 3 * * ?")
    public void scheduledPurge() {
        try {
            purge();
        } catch (Exception e) {
            log.error("User activity log purge failed", e);
        }
    }

    /** Returns how many rows were removed. */
    @Transactional
    public int purge() {
        int removed = repository.deleteByCreatedAtBefore(logRetentionService.cutoff());
        if (removed > 0) {
            log.info("Purged {} user activity log rows past retention", removed);
        }
        return removed;
    }
}
