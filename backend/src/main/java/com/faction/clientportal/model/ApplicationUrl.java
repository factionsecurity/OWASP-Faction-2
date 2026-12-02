package com.faction.clientportal.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One address of an application: a URL or a server/host name. Exactly one entry of an
 * application's list is the primary. Stored as JSON; an entry stored without the
 * {@code primary} key reads as not primary. Keep derived helpers off this class, they
 * would be serialized into the column.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApplicationUrl {
    private String url;
    private String title;
    private boolean primary;

    public ApplicationUrl(String url, String title) {
        this(url, title, false);
    }
}
