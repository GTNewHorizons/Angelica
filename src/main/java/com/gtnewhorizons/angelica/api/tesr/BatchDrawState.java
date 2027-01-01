package com.gtnewhorizons.angelica.api.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.BatchDrawDefaults;

/** Wraps every batched entity, block entity and deferred text draw. */
public interface BatchDrawState {
    static BatchDrawState set(BatchDrawState state) {
        return BatchDrawDefaults.setDrawState(state);
    }

    /** @return true if {@link #end()} should run after the draws */
    boolean begin();

    void end();
}
