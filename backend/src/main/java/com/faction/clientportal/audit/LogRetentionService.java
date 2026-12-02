package com.faction.clientportal.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** How long logs are kept. Every nightly log purge asks {@link #cutoff()}. */
@Service
@RequiredArgsConstructor
public class LogRetentionService {

    public static final int DEFAULT_DAYS = 30;
    public static final int MIN_DAYS = 1;
    public static final int MAX_DAYS = 3650;

    private static final String SINGLETON_ID = "singleton";

    private final LogRetentionConfigRepository repository;

    /** The stored number of days, or {@link #DEFAULT_DAYS} when it has never been set. */
    public int getDays() {
        return repository.findById(SINGLETON_ID).map(LogRetentionConfig::getDays).orElse(DEFAULT_DAYS);
    }

    public int setDays(int days) {
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new IllegalArgumentException(
                    "Retention must be between " + MIN_DAYS + " and " + MAX_DAYS + " days");
        }
        LogRetentionConfig config = repository.findById(SINGLETON_ID)
                .orElse(LogRetentionConfig.builder().id(SINGLETON_ID).build());
        config.setDays(days);
        return repository.save(config).getDays();
    }

    /** Anything older than this (UTC) is past retention. */
    public LocalDateTime cutoff() {
        return LocalDateTime.now(ZoneOffset.UTC).minusDays(getDays());
    }
}
