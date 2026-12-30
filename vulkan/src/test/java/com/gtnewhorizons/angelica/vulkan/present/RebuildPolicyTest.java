package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.vulkan.present.RebuildPolicy.Reason;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RebuildPolicyTest {

    private final RebuildPolicy policy = new RebuildPolicy();

    private int suboptimalPresentsUntilRebuild() {
        int n = 0;
        while (policy.reason() == Reason.NONE) {
            policy.presentedSuboptimal();
            n++;
        }
        return n;
    }

    @Test
    void aRequiredRebuildStaysRequired() {
        assertEquals(Reason.REQUIRED, policy.reason(), "the first one");
        policy.presentedSuboptimal();
        assertEquals(Reason.REQUIRED, policy.reason());
        policy.rebuilt(false);
        policy.presentedSuboptimal();
        policy.requested();
        assertEquals(Reason.REQUIRED, policy.reason());
    }

    @Test
    void theFirstSuboptimalPresentAsksForARebuild() {
        policy.rebuilt(false);
        assertEquals(1, suboptimalPresentsUntilRebuild());
    }

    @Test
    void aRebuildThatChangedNothingIsRetriedLessAndLessOften() {
        policy.rebuilt(false);
        suboptimalPresentsUntilRebuild();
        policy.rebuilt(true);
        assertEquals(RebuildPolicy.FIRST_PATIENCE, suboptimalPresentsUntilRebuild());
        policy.rebuilt(true);
        assertEquals(2 * RebuildPolicy.FIRST_PATIENCE, suboptimalPresentsUntilRebuild());
    }

    @Test
    void aNewExtentEndsThePatience() {
        policy.rebuilt(false);
        suboptimalPresentsUntilRebuild();
        policy.rebuilt(false);
        assertEquals(1, suboptimalPresentsUntilRebuild());
    }

    @Test
    void aRequiredRebuildEndsThePatience() {
        policy.rebuilt(false);
        suboptimalPresentsUntilRebuild();
        policy.rebuilt(true);
        policy.requested();
        policy.rebuilt(true);
        assertEquals(1, suboptimalPresentsUntilRebuild());
    }
}
