package com.faction.clientportal.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface LogRetentionConfigRepository extends JpaRepository<LogRetentionConfig, String> {
}
