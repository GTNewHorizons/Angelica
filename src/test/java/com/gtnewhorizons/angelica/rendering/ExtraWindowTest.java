package com.gtnewhorizons.angelica.rendering;

import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ExtraWindowTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long JITTER = 1_000_000L;

    @ParameterizedTest
    @CsvSource({ "0, false, 144, 1000", "30, false, 144, 30", "0, true, 144, 143", "30, true, 144, 30", "200, true, 144, 143", "0, true, 0, 59" })
    void picturesPerSecond(int maxFps, boolean waitsForDisplay, int refreshHz, int expected) {
        final long frameNanos = ExtraWindow.frameNanos(maxFps, waitsForDisplay, refreshHz);
        assertEquals(expected, shown(1000, 1000, 0L, frameNanos), 1);
    }

    @Test
    void noPictureIsLostAtTheRateOfTheGame() {
        assertEquals(100, shown(100, 60, JITTER, ExtraWindow.frameNanos(60, false, 0)), 1);
    }

    private static int shown(int gameFrames, int gameFps, long jitter, long frameNanos) {
        long last = -SECOND;
        int shown = 0;
        for (int i = 0; i < gameFrames; i++) {
            final long now = i * SECOND / gameFps + i % 2 * jitter;
            if (now - last < frameNanos) continue;
            last = ExtraWindow.frameStart(last, now, frameNanos);
            shown++;
        }
        return shown;
    }

    @Test
    void shutdownClosesEveryOpenWindow() {
        final WindowOutput first = mock(WindowOutput.class);
        final WindowOutput second = mock(WindowOutput.class);
        new ExtraWindow(null, first);
        new ExtraWindow(null, second);
        ExtraWindow.closeAll();
        verify(first).close();
        verify(second).close();
    }
}
