package com.gtnewhorizons.angelica.vulkan.present;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
final class FramesAhead {

    static final int MAX = 3;
    static final int WINDOW = 30;
    private static final int LATE_ALLOWED = 2;
    private static final int LONGEST_GAP = 5;
    private static final int FIRST_PATIENCE = 8;
    private static final int MAX_PATIENCE = 128;

    @Getter(AccessLevel.PACKAGE) private int count;
    private long lastShown;
    private int frames;
    private int late;
    private long steady;
    private long lost;
    private long lostBefore;
    private int trial;
    private int rest;
    private int patience = FIRST_PATIENCE;

    void shown(long now, long refreshNanos) {
        final long gap = now - lastShown;
        lastShown = now;
        if (refreshNanos == 0L) return;
        frames++;
        lost += Math.max(0L, Math.min(gap, LONGEST_GAP * refreshNanos) - refreshNanos);
        if (gap * 2L > refreshNanos * 3L) late++;
        else steady += gap;
        if (frames == WINDOW || trial < 0 && late > LATE_ALLOWED) windowEnded(refreshNanos);
    }

    private void windowEnded(long refreshNanos) {
        final boolean isSlow = late > LATE_ALLOWED || steady * 100L > (frames - late) * refreshNanos * 103L;
        rest--;
        if (trial < 0 && isSlow) {
            count++;
            rest = patience;
            patience = Math.min(patience * 2, MAX_PATIENCE);
        } else if (trial > 0 && !isSlow) {
            rest = patience;
        } else if (trial > 0 && lost * 10L >= lostBefore * 9L) {
            count--;
            rest = FIRST_PATIENCE;
        }
        trial = rest > 0 ? 0 : isSlow ? 1 : -1;
        if (count + trial < 0 || count + trial > MAX) trial = 0;
        count += trial;
        lostBefore = lost;
        frames = late = 0;
        steady = lost = 0L;
    }
}
