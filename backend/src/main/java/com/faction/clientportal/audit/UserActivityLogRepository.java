package com.faction.clientportal.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface UserActivityLogRepository
        extends JpaRepository<UserActivityLog, String>, JpaSpecificationExecutor<UserActivityLog> {

    /** Deletes every row older than {@code cutoff}; returns how many went. */
    @Transactional
    @Modifying
    @Query("DELETE FROM UserActivityLog l WHERE l.createdAt < :cutoff")
    int deleteByCreatedAtBefore(@Param("cutoff") LocalDateTime cutoff);

    /** Every record type present, sorted. */
    @Query("SELECT DISTINCT l.recordType FROM UserActivityLog l WHERE l.recordType IS NOT NULL ORDER BY l.recordType")
    List<String> findRecordTypes();
}
