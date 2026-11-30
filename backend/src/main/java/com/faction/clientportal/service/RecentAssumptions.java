package com.faction.clientportal.service;

import com.faction.clientportal.model.RecentAssumption;

import java.util.ArrayList;
import java.util.List;

/** The short most-recent-first list of roles a super admin has viewed the app as. */
public final class RecentAssumptions {

    public static final int MAX = 3;

    private RecentAssumptions() {
    }

    /**
     * {@code current} with {@code latest} in front: an earlier equal entry is dropped, the list is
     * cut to {@link #MAX}, and a null {@code current} counts as empty. Returns a new list.
     */
    public static List<RecentAssumption> push(List<RecentAssumption> current, RecentAssumption latest) {
        List<RecentAssumption> result = new ArrayList<>();
        result.add(latest);
        if (current != null) {
            for (RecentAssumption entry : current) {
                if (result.size() >= MAX) break;
                if (!entry.equals(latest)) result.add(entry);
            }
        }
        return result;
    }
}
