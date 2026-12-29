package com.gtnewhorizons.angelica.glsm.profiling;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class GpuFrameTimes {

    private static final int FRAMES = 16;
    private static final int PRINTED = 4;

    private final int[] startQueries = new int[FRAMES];
    private final int[] endQueries = new int[FRAMES];
    private final int[] startedFrame = new int[FRAMES];
    private final int[] endedFrame = new int[FRAMES];
    private int frame = 1;
    private boolean asked;
    private boolean supported;

    void nextFrame() {
        frame++;
    }

    void start() {
        if (!asked) {
            asked = true;
            supported = RENDER_BACKEND.supportsGpuProfiling();
        }
        if (!supported) return;
        mark(startQueries);
        startedFrame[slot(frame)] = frame;
    }

    boolean isSupported() {
        return supported;
    }

    void end() {
        final int slot = slot(frame);
        if (startedFrame[slot] != frame || endedFrame[slot] == frame) return;
        mark(endQueries);
        endedFrame[slot] = frame;
    }

    private void mark(int[] queries) {
        final int slot = slot(frame);
        if (queries[slot] == 0) queries[slot] = RENDER_BACKEND.genQuery();
        RENDER_BACKEND.queryCounter(queries[slot]);
    }

    private static int slot(int frame) {
        return Math.floorMod(frame, FRAMES);
    }

    private boolean isReady(int of) {
        final int slot = slot(of);
        return of > 0 && endedFrame[slot] == of && RENDER_BACKEND.isQueryResultAvailable(startQueries[slot]) && RENDER_BACKEND.isQueryResultAvailable(endQueries[slot]);
    }

    void append(StringBuilder line) {
        int oldest = -1;
        int ready = 0;
        for (int age = 0; age < FRAMES && ready < PRINTED; age++) {
            if (!isReady(frame - age)) continue;
            oldest = age;
            ready++;
        }
        for (int age = oldest; age >= 0; age--) {
            final int of = frame - age;
            if (!isReady(of)) continue;
            final long start = RENDER_BACKEND.getQueryResult64(startQueries[slot(of)]);
            line.append(age == oldest ? " | GPU: " : "; ").append(age).append(" frames ago ")
                .append((RENDER_BACKEND.getQueryResult64(endQueries[slot(of)]) - start) / 1_000_000L).append(" ms from start to end");
            if (isReady(of - 1)) line.append(", ").append((start - RENDER_BACKEND.getQueryResult64(endQueries[slot(of - 1)])) / 1_000_000L).append(" ms after the one before");
        }
    }
}
