package com.faction.clientportal.audit;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The one "keep logs for N days" setting. A singleton row, like {@code RegionConfig}. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "log_retention_config")
public class LogRetentionConfig {

    @Id
    private String id;

    @Builder.Default
    private int days = 30;
}
