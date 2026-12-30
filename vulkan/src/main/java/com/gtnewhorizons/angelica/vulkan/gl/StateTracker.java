package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import org.jetbrains.annotations.Nullable;

final class StateTracker {

    private final int[] seen = new int[GLContextState.GEN_COUNT];
    private @Nullable GLContextState context;

    int moved(GLContextState c) {
        final int[] now = c.generations;
        if (c != context) {
            System.arraycopy(now, 0, seen, 0, GLContextState.GEN_COUNT);
            context = c;
            return GLContextState.GEN_ALL;
        }
        int moved = 0;
        for (int i = 0; i < GLContextState.GEN_COUNT; i++) {
            if (seen[i] == now[i]) continue;
            seen[i] = now[i];
            moved |= 1 << i;
        }
        return moved;
    }

    void forget() {
        context = null;
    }
}
