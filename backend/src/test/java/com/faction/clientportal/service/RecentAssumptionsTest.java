package com.faction.clientportal.service;

import com.faction.clientportal.model.RecentAssumption;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RecentAssumptionsTest {

    private final RecentAssumption a = new RecentAssumption("a", null, null);
    private final RecentAssumption b = new RecentAssumption("b", null, null);
    private final RecentAssumption c = new RecentAssumption("c", "o1", null);
    private final RecentAssumption d = new RecentAssumption("d", "o1", "s1");

    @Test
    void newestFirstAndCappedAtThree() {
        List<RecentAssumption> list = null;
        for (RecentAssumption next : List.of(a, b, c, d)) {
            list = RecentAssumptions.push(list, next);
        }
        assertThat(list).containsExactly(d, c, b);
    }

    @Test
    void reassumingMovesToFront() {
        List<RecentAssumption> result = RecentAssumptions.push(List.of(c, b, a), a);
        assertThat(result).containsExactly(a, c, b);
    }

    @Test
    void sameRoleDifferentOrgIsDistinct() {
        RecentAssumption r1o1 = new RecentAssumption("r1", "o1", null);
        RecentAssumption r1o2 = new RecentAssumption("r1", "o2", null);
        assertThat(RecentAssumptions.push(List.of(r1o1), r1o2)).containsExactly(r1o2, r1o1);
    }

    @Test
    void nullListTreatedAsEmpty() {
        assertThat(RecentAssumptions.push(null, a)).containsExactly(a);
    }
}
