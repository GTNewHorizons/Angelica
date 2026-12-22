package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;

import java.util.Arrays;

public final class ArrayStateStack implements CowStateStack<ArrayStateStack> {

    private final CowDepths cow;
    private final boolean indexed;
    private final long[] values;
    private final long[][] slots;
    private final boolean[] slotSplit;
    private boolean split;
    private int[] generations;
    private int generationGroup;

    private ArrayStateStack(int id, int length, boolean indexed, int restoreBit) {
        cow = new CowDepths(restoreBit);
        cow.id = id;
        this.indexed = indexed;
        this.split = !indexed;
        values = new long[length];
        slots = new long[GLStateManager.STATE_SLOTS][length];
        slotSplit = new boolean[GLStateManager.STATE_SLOTS];
    }

    // Read through the GLSM per-index accessors: values are stale until split.
    public static ArrayStateStack indexed(int id, int length, int restoreBit) {
        return new ArrayStateStack(id, length, true, restoreBit);
    }

    public static ArrayStateStack plain(int id, int length, int restoreBit) {
        return new ArrayStateStack(id, length, false, restoreBit);
    }

    public boolean isSplit() {
        return split;
    }

    public void setSplit(boolean split) {
        if (!indexed) throw new IllegalStateException("plain array state is always authoritative");
        this.split = split;
    }

    public void trackGeneration(int[] generations, int group) {
        this.generations = generations;
        generationGroup = group;
    }

    // Returns true when the caller must seed slot 0 from the global state, then call splitFromFirst.
    public boolean prepareWrite(int index) {
        if (!split || index != 0) beforeModify();
        if (generations != null) generations[generationGroup]++;
        return !split;
    }

    public void unsplit() {
        if (!split) return;
        beforeModify();
        setSplit(false);
    }

    public void splitFromFirst(int stride) {
        for (int i = stride; i < values.length; i++) values[i] = values[i % stride];
        setSplit(true);
    }

    public int getInt(int i) {
        return (int) values[i];
    }

    public void setInt(int i, int value) {
        values[i] = value;
    }

    public float getFloat(int i) {
        return Float.intBitsToFloat((int) values[i]);
    }

    public void setFloat(int i, float value) {
        values[i] = Float.floatToRawIntBits(value);
    }

    public double getDouble(int i) {
        return Double.longBitsToDouble(values[i]);
    }

    public void setDouble(int i, double value) {
        values[i] = Double.doubleToRawLongBits(value);
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public void captureSlot(int s) {
        slotSplit[s] = split;
        if (split) System.arraycopy(values, 0, slots[s], 0, values.length);
    }

    @Override
    public void restoreSlot(int s) {
        split = slotSplit[s];
        if (split) System.arraycopy(slots[s], 0, values, 0, values.length);
    }

    @Override
    public boolean slotChanged(int slot) {
        return split != slotSplit[slot] || (split && !Arrays.equals(values, slots[slot]));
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
