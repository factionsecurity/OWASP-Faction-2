package com.faction.clientportal.audit;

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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * One sign-in, failed sign-in or sign-out. Append-only: nothing edits a row, and rows leave only
 * through the nightly purge. No password, hash or token is ever stored here. The user is kept as a
 * plain id and name with no foreign key, so the record outlives the account.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "user_access_log", indexes = {
    @Index(name = "idx_user_access_log_created_at", columnList = "created_at"),
    @Index(name = "idx_user_access_log_user_id", columnList = "user_id")
})
public class UserAccessLog {

    public enum Event { SIGN_IN, SIGN_IN_FAILED, SIGN_OUT }

    public enum Method { PASSWORD, SSO }

    public enum FailureReason { BAD_CREDENTIALS, ACCOUNT_DISABLED, ACCOUNT_LOCKED, SSO_REJECTED, OTHER }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    /** UTC. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Event event;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Method method;

    /** Null when the typed name matched no account. */
    @Column(name = "user_id")
    private String userId;

    /** The account's name, or for a failed sign-in what was typed. */
    private String username;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_reason", length = 32)
    private FailureReason failureReason;

    @Column(name = "ip_address", length = 64)
    private String ipAddress;

    @Column(name = "user_agent", length = 512)
    private String userAgent;
}
