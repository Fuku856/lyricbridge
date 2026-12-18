package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReconnectPlanTest {

    private final ReconnectPlan plan = new ReconnectPlan();

    private void useUp(long now) {
        for (long d : ReconnectPlan.DELAYS_MS) {
            assertEquals(d, plan.nextDelay(now));
        }
    }

    @Test
    public void givesUpAfterAFewAttempts() {
        useUp(0);
        assertEquals(-1, plan.nextDelay(0));
        assertEquals(-1, plan.nextDelay(1_000_000));
    }

    @Test
    public void startsOverAfterAStableConnection() {
        useUp(0);
        plan.onConnected(100_000);
        assertEquals(ReconnectPlan.DELAYS_MS[0],
                plan.nextDelay(100_000 + ReconnectPlan.STABLE_MS));
    }

    @Test
    public void aConnectionThatDropsAtOnceStillCounts() {
        long now = 1000;
        for (long d : ReconnectPlan.DELAYS_MS) {
            plan.onConnected(now);
            now += 500;
            assertEquals(d, plan.nextDelay(now));
        }
        plan.onConnected(now);
        assertEquals(-1, plan.nextDelay(now + 500));
    }

    @Test
    public void resetStartsOver() {
        useUp(0);
        plan.reset();
        assertEquals(ReconnectPlan.DELAYS_MS[0], plan.nextDelay(0));
    }

    @Test
    public void onlyALastingConnectionIsStable() {
        assertFalse(plan.wasStable(0)); // まだつながっていない
        plan.onConnected(1000);
        assertFalse(plan.wasStable(1000 + ReconnectPlan.STABLE_MS - 1));
        assertTrue(plan.wasStable(1000 + ReconnectPlan.STABLE_MS));
        plan.nextDelay(1000 + ReconnectPlan.STABLE_MS);
        assertFalse(plan.wasStable(1000 + ReconnectPlan.STABLE_MS)); // 切れたあとは数えない
    }
}
