package com.gtnewhorizons.angelica.vulkan.sync;

import java.util.ArrayList;
import java.util.List;

public final class SubmitHistory {

    public static final int SIZE = 32;

    private final long[] values = new long[SIZE];
    private final long[] times = new long[SIZE];
    private final int[] commandBuffers = new int[SIZE];
    private final String[] threads = new String[SIZE];
    private final String[] labels = new String[SIZE];
    private long count;

    public synchronized void record(long timelineValue, String thread, int buffers, String label) {
        final int i = (int) (count % SIZE);
        values[i] = timelineValue;
        times[i] = System.nanoTime();
        commandBuffers[i] = buffers;
        threads[i] = thread;
        labels[i] = label;
        count++;
    }

    public synchronized List<String> describe() {
        final int n = (int) Math.min(count, SIZE);
        final List<String> out = new ArrayList<>(n);
        for (long s = count - n; s < count; s++) {
            final int i = (int) (s % SIZE);
            out.add("value " + values[i] + " from '" + threads[i] + "': " + commandBuffers[i] + " command buffers, " + labels[i] + ", t=" + times[i]);
        }
        return out;
    }
}
