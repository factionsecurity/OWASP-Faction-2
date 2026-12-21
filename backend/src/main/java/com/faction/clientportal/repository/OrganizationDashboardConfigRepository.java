package com.faction.clientportal.repository;

import com.faction.clientportal.model.OrganizationDashboardConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OrganizationDashboardConfigRepository extends JpaRepository<OrganizationDashboardConfig, String> {
}
