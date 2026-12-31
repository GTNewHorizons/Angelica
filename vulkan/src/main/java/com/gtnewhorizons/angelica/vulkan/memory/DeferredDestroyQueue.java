package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;

import java.util.Arrays;

public final class DeferredDestroyQueue {

    private static final int INITIAL_CAPACITY = 64;

    private long[] points = new long[INITIAL_CAPACITY];
    private Destroyable[] entries = new Destroyable[INITIAL_CAPACITY];
    private Destroyable[] spare = new Destroyable[INITIAL_CAPACITY];
    private int size;

    public synchronized void retire(long point, Destroyable destroyable) {
        if (size == entries.length) {
            points = Arrays.copyOf(points, size * 2);
            entries = Arrays.copyOf(entries, size * 2);
        }
        points[size] = point;
        entries[size++] = destroyable;
    }

    public void drain(TimelineView view) {
        synchronized (this) {
            if (size == 0) return;
        }
        drain(view.completed());
    }

    public void drainAll() {
        while (drain(Long.MAX_VALUE)) {}
    }

    private boolean drain(long completed) {
        final Destroyable[] due;
        int count = 0;
        synchronized (this) {
            if (size == 0) return false;
            due = spare != null && spare.length >= size ? spare : new Destroyable[entries.length];
            spare = null;
            int kept = 0;
            for (int i = 0; i < size; i++) {
                if (points[i] <= completed) {
                    due[count++] = entries[i];
                } else {
                    points[kept] = points[i];
                    entries[kept++] = entries[i];
                }
            }
            Arrays.fill(entries, kept, size, null);
            size = kept;
        }
        for (int i = 0; i < count; i++) {
            due[i].destroy();
        }
        Arrays.fill(due, 0, count, null);
        synchronized (this) {
            spare = due;
        }
        return count > 0;
    }
}
