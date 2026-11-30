package com.gtnewhorizons.angelica.rendering.celeritas;

/// Hands pass 1 block entities and pass 1 world drawers to exactly one of the two places that can draw them each
/// frame: early, before translucent terrain, or late, in vanilla's pass 1 renderEntities.
final class PassOneSchedule {

    private enum State { NONE, PENDING, DRAWN_EARLY }

    private State state = State.NONE;

    /// Pass 0 block entities are done, so pass 1 is up for grabs
    void markPending() {
        state = State.PENDING;
    }

    /// False unless pass 1 is pending and unclaimed. Once this returns true the late path skips pass 1, so the early
    /// path has to draw all of it.
    boolean claimEarly() {
        if (state != State.PENDING) return false;
        state = State.DRAWN_EARLY;
        return true;
    }

    /// Whether a claimed early pass has anything to draw
    static boolean earlyHasWork(boolean blockEntities, boolean drawers) {
        return blockEntities || drawers;
    }

    /// The late path's turn, true unless the early path claimed pass 1. Ends the frame either way.
    boolean takeLate() {
        final boolean late = state != State.DRAWN_EARLY;
        state = State.NONE;
        return late;
    }
}
