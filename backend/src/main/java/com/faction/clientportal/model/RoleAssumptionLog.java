package com.faction.clientportal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One time a super admin started or resumed viewing the app as another role. Names are stored
 * alongside ids so the log still reads correctly after a role or organization is renamed or deleted.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "role_assumption_log", indexes = {
    @Index(name = "idx_role_assumption_log_created_at", columnList = "created_at")
})
public class RoleAssumptionLog {

    public enum Action { ASSUME, RESUME }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(nullable = false)
    private String username;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Action action;

    @Column(name = "role_id")
    private String roleId;

    @Column(name = "role_name")
    private String roleName;

    @Column(name = "organization_id")
    private String organizationId;

    @Column(name = "organization_name")
    private String organizationName;

    @Column(name = "sub_organization_id")
    private String subOrganizationId;

    @Column(name = "sub_organization_name")
    private String subOrganizationName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
