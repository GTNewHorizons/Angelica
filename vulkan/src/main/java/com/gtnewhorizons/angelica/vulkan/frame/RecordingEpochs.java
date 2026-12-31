package com.gtnewhorizons.angelica.vulkan.frame;

import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.ArrayList;

@Accessors(fluent = true)
public final class RecordingEpochs {

    static final int RING = 64;

    private static final long OPEN = 1L;

    interface Parked {
        void submitted(long point);
    }

    private final long[] points = new long[RING];
    private volatile long state;
    private volatile boolean released;
    @Getter private long lastSubmitted;
    private ArrayList<Parked> parked = new ArrayList<>();
    private ArrayList<Parked> spare = new ArrayList<>();

    public long begin() {
        final long s = state;
        if ((s & OPEN) != 0L) return s >> 1;
        if (released) throw new IllegalStateException("recording on a released recorder");
        final long epoch = (s >> 1) + 1L;
        state = epoch << 1 | OPEN;
        return epoch;
    }

    public boolean isOpen() {
        return (state & OPEN) != 0L;
    }

    public long openEpoch() {
        final long s = state;
        return (s & OPEN) != 0L ? s >> 1 : 0L;
    }

    public void submitted(long point) {
        final long reached = Math.max(lastSubmitted, point);
        lastSubmitted = reached;
        final ArrayList<Parked> due;
        synchronized (this) {
            final long s = state;
            if ((s & OPEN) == 0L) return;
            points[(int) ((s >> 1) % RING)] = reached;
            state = s & ~OPEN;
            due = parked;
            parked = spare;
        }
        for (int i = 0; i < due.size(); i++) {
            due.get(i).submitted(reached);
        }
        due.clear();
        spare = due;
    }

    void follow(long point) {
        lastSubmitted = Math.max(lastSubmitted, point);
    }

    public void release() {
        if (isOpen()) throw new IllegalStateException("releasing a recorder with an open recording");
        released = true;
    }

    boolean isReleased() {
        return released;
    }

    synchronized boolean park(long epoch, Parked p) {
        if (state != (epoch << 1 | OPEN)) return false;
        parked.add(p);
        return true;
    }

    synchronized boolean parkIfOpen(Parked p) {
        if (!isOpen()) return false;
        parked.add(p);
        return true;
    }

    long resolve(long epoch) {
        if (epoch == 0L) return 0L;
        final long s = state;
        final long newest = (s & OPEN) != 0L ? (s >> 1) - 1L : s >> 1;
        if (epoch > newest) throw new IllegalStateException("epoch " + epoch + " is not submitted, newest is " + newest);
        return points[(int) (Math.max(epoch, newest - RING + 1L) % RING)];
    }
}
