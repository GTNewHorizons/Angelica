package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.GLStateManager;

public final class FramebufferState {
    public final int[] drawBuffers = new int[GLStateManager.MAX_DRAW_BUFFERS];
    public int readBuffer;
    public boolean redrawnEachFrame;

    public FramebufferState(int drawBuffer, int readBuffer) {
        drawBuffers[0] = drawBuffer;
        this.readBuffer = readBuffer;
    }
}
