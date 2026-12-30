package com.gtnewhorizons.angelica.vulkan.present;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FramesAheadTest {

    private static final long REFRESH = 1_000_000L;
    private static final int HITCH_EVERY = 40;

    private final FramesAhead ahead = new FramesAhead();
    private final long[] shown = new long[100_000];
    private int frame = FramesAhead.MAX + 1;
    private long free;
    private int most;

    private double play(int windows, double refreshesToTheScreen, double work, double hitch) {
        final int frames = windows * FramesAhead.WINDOW;
        final long since = shown[frame - 1];
        most = 0;
        for (int i = 0; i < frames; i++, frame++) {
            final long start = Math.max(free, shown[frame - 1 - ahead.count()]);
            free = start + (long) ((frame % HITCH_EVERY == 0 ? hitch : work) * REFRESH);
            final long done = start + (long) (Math.max(refreshesToTheScreen, work) * REFRESH);
            final boolean showsAnyTime = refreshesToTheScreen % 1.0 != 0.0;
            shown[frame] = Math.max(shown[frame - 1] + REFRESH, showsAnyTime ? done : (Math.ceilDiv(free, REFRESH) + (long) refreshesToTheScreen - 1L) * REFRESH);
            ahead.shown(Math.max(free, shown[frame - ahead.count()]), REFRESH);
            most = Math.max(most, ahead.count());
        }
        return (double) (shown[frame - 1] - since) / frames / REFRESH;
    }

    @ParameterizedTest
    @CsvSource({"1, 0", "2, 1", "3, 2", "4, 3", "1.1, 1", "1.25, 1", "2.5, 2"})
    void allowsAsManyFramesAheadAsTheFullRateNeeds(double toTheScreen, int needed) {
        play(8, toTheScreen, 0.5, 0.5);
        assertEquals(needed, ahead.count());
        assertTrue(play(1_000, toTheScreen, 0.5, 0.5) < 1.01);
        assertEquals(needed, most);
    }

    @Test
    void aHitchNowAndThenChangesNothing() {
        play(500, 1, 0.5, 6.0);
        assertEquals(0, most);
    }

    @Test
    void findsTheRateSoonAfterALongSlowTime() {
        play(500, 3, 5.0, 5.0);
        play(20, 3, 0.5, 0.5);
        assertEquals(2, ahead.count());
    }

    @Test
    void goesDownAgainWhenTheDisplayGetsFaster() {
        play(300, 4, 0.5, 0.5);
        play(300, 1, 0.5, 0.5);
        assertEquals(0, ahead.count());
    }
}
