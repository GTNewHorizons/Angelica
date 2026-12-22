package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;

import java.util.Arrays;

public final class DrawBuffersStack implements CowStateStack<DrawBuffersStack> {

    private final CowDepths cow;
    private final int[][] slots = new int[GLStateManager.STATE_SLOTS][GLStateManager.MAX_DRAW_BUFFERS];
    private final int[] restored = new int[GLStateManager.MAX_DRAW_BUFFERS];
    private FramebufferState current;

    public DrawBuffersStack(int id, int restoreBit, FramebufferState initial) {
        cow = new CowDepths(restoreBit);
        cow.id = id;
        current = initial;
    }

    public int[] restored() {
        return restored;
    }

    public FramebufferState current() {
        return current;
    }

    public void setCurrent(FramebufferState state) {
        current = state;
    }

    public int getValue() {
        return current.drawBuffers[0];
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public void captureSlot(int s) {
        System.arraycopy(current.drawBuffers, 0, slots[s], 0, GLStateManager.MAX_DRAW_BUFFERS);
    }

    @Override
    public void restoreSlot(int s) {
        System.arraycopy(slots[s], 0, restored, 0, GLStateManager.MAX_DRAW_BUFFERS);
    }

    @Override
    public boolean slotChanged(int slot) {
        return !Arrays.equals(current.drawBuffers, slots[slot]);
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && slotChanged(cow.top());
    }

    @Override
    public int stackId() {
        return cow.id;
    }
}
