package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;

public final class ReadBufferStack implements CowStateStack<ReadBufferStack> {

    private final CowDepths cow;
    private final int[] slots = new int[GLStateManager.STATE_SLOTS];
    private int restored;
    private FramebufferState current;

    public ReadBufferStack(int id, int restoreBit, FramebufferState initial) {
        cow = new CowDepths(restoreBit);
        cow.id = id;
        current = initial;
    }

    public int restored() {
        return restored;
    }

    public FramebufferState current() {
        return current;
    }

    public void setCurrent(FramebufferState state) {
        current = state;
    }

    public int getValue() {
        return current.readBuffer;
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public void captureSlot(int s) {
        slots[s] = current.readBuffer;
    }

    @Override
    public void restoreSlot(int s) {
        restored = slots[s];
    }

    @Override
    public boolean slotChanged(int slot) {
        return current.readBuffer != slots[slot];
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
