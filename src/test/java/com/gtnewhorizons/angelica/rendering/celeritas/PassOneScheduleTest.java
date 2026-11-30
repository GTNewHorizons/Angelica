package com.gtnewhorizons.angelica.rendering.celeritas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassOneScheduleTest {

    /// What each path drew in one frame
    private static final class Frame {
        int earlyBlockEntities, earlyDrawers, lateBlockEntities, lateDrawers;
    }

    /// One frame in the order the renderer runs it. Pass 0 block entities mark pass 1 pending, then the early hook runs
    /// before translucent terrain (unless the option is off, debug view is on or it's the shadow pass), then vanilla's
    /// pass 1 renderEntities gives the late path its turn. Mirrors renderBlockEntitiesBeforeTranslucent and
    /// celeritas$renderTileEntities, so keep it in step with them.
    private static Frame runFrame(PassOneSchedule schedule, boolean earlyHook, boolean blockEntities, boolean drawers) {
        final Frame frame = new Frame();
        schedule.markPending();
        if (earlyHook && schedule.claimEarly() && PassOneSchedule.earlyHasWork(blockEntities, drawers)) {
            if (blockEntities) frame.earlyBlockEntities++;
            if (drawers) frame.earlyDrawers++;
        }
        if (schedule.takeLate()) {
            if (blockEntities) frame.lateBlockEntities++;
            if (drawers) frame.lateDrawers++;
        }
        return frame;
    }

    @Test
    void everyCombinationDrawsPassOneExactlyOnce() {
        final PassOneSchedule schedule = new PassOneSchedule();
        // Two frames each on one schedule, so a frame that leaves state behind breaks the next
        for (int frameNo = 0; frameNo < 2; frameNo++) {
            for (int bits = 0; bits < 8; bits++) {
                final boolean earlyHook = (bits & 1) != 0;
                final boolean blockEntities = (bits & 2) != 0;
                final boolean drawers = (bits & 4) != 0;
                final String name = "earlyHook=" + earlyHook + " blockEntities=" + blockEntities + " drawers="
                    + drawers + " frame=" + frameNo;
                final Frame frame = runFrame(schedule, earlyHook, blockEntities, drawers);

                assertEquals(blockEntities ? 1 : 0, frame.earlyBlockEntities + frame.lateBlockEntities, name);
                assertEquals(drawers ? 1 : 0, frame.earlyDrawers + frame.lateDrawers, name);
                // With the early hook on, anything in pass 1 goes before translucent terrain
                if (earlyHook) {
                    assertEquals(0, frame.lateBlockEntities + frame.lateDrawers, name);
                }
            }
        }
    }

    @Test
    void passOneDrawersRunEarlyWithNoPassOneBlockEntities() {
        // Default setup, a translucent drawer and no pass 1 block entity in view. The claim cancels the late path, so
        // the early path has to run the drawer.
        final Frame frame = runFrame(new PassOneSchedule(), true, false, true);
        assertEquals(1, frame.earlyDrawers);
        assertEquals(0, frame.lateDrawers);
    }

    @Test
    void earlyClaimsOncePerFrame() {
        final PassOneSchedule schedule = new PassOneSchedule();
        schedule.markPending();
        assertTrue(schedule.claimEarly());
        assertFalse(schedule.claimEarly());
        assertFalse(schedule.takeLate());
    }

    @Test
    void earlyCantClaimWithoutPassZero() {
        final PassOneSchedule schedule = new PassOneSchedule();
        assertFalse(schedule.claimEarly());
        assertTrue(schedule.takeLate());
    }

    @Test
    void lateEndsTheFrame() {
        final PassOneSchedule schedule = new PassOneSchedule();
        schedule.markPending();
        assertTrue(schedule.takeLate());
        // Nothing pending until the next pass 0
        assertFalse(schedule.claimEarly());
    }
}
