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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One successful change, and who made it. Append-only: nothing edits a row, and rows leave only
 * through the nightly purge. No request body, password, key or token is ever stored here. The
 * actor is kept as a plain id and name with no foreign key, so the record outlives the account.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "user_activity_log", indexes = {
    @Index(name = "idx_user_activity_log_created_at", columnList = "created_at"),
    @Index(name = "idx_user_activity_log_actor_id", columnList = "actor_id"),
    @Index(name = "idx_user_activity_log_record_type", columnList = "record_type")
})
public class UserActivityLog {

    /** How the change reached the platform. */
    public enum Via { WEB, API_KEY, MCP }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    /** UTC. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** The real user's id — never a role being viewed as. Null for an anonymous or system caller. */
    @Column(name = "actor_id")
    private String actorId;

    /** The real user's name, a system key's principal, or {@code anonymous}. */
    @Column(name = "actor_username")
    private String actorUsername;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Via via;

    /** The API key's name when {@link #via} is {@link Via#API_KEY}. */
    @Column(name = "via_name")
    private String viaName;

    /** The role an administrator was viewing the app as, when they were. */
    @Column(name = "viewing_as")
    private String viewingAs;

    @Column(length = 64)
    private String verb;

    @Column(name = "record_type", length = 128)
    private String recordType;

    @Column(name = "record_id")
    private String recordId;

    @Column(name = "record_name", length = 512)
    private String recordName;

    @Column(length = 512)
    private String context;

    @Column(length = 1000)
    private String summary;

    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    private List<FieldChange> changes = new ArrayList<>();

    @Column(name = "ip_address", length = 64)
    private String ipAddress;
}
