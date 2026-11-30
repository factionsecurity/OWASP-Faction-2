package com.faction.clientportal.repository;

import com.faction.clientportal.model.RoleAssumptionLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleAssumptionLogRepository extends JpaRepository<RoleAssumptionLog, String> {

    Page<RoleAssumptionLog> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
