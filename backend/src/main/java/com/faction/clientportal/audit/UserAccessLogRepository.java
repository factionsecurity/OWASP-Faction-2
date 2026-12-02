package com.faction.clientportal.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

public interface UserAccessLogRepository
        extends JpaRepository<UserAccessLog, String>, JpaSpecificationExecutor<UserAccessLog> {

    /** Deletes every row older than {@code cutoff}; returns how many went. */
    @Transactional
    @Modifying
    @Query("DELETE FROM UserAccessLog l WHERE l.createdAt < :cutoff")
    int deleteByCreatedAtBefore(@Param("cutoff") LocalDateTime cutoff);
}
