package com.gtnewhorizons.angelica.vulkan.frame;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingEpochsTest {

    private final RecordingEpochs epochs = new RecordingEpochs();

    @Test
    void anUnsubmittedEpochDoesNotResolve() {
        final long e = epochs.begin();
        assertThrows(IllegalStateException.class, () -> epochs.resolve(e));
    }

    @Test
    void anEvictedEpochResolvesLate() {
        epochs.begin();
        epochs.submitted(10L);
        final int newest = RecordingEpochs.RING * 2;
        for (int i = 2; i <= newest; i++) {
            epochs.begin();
            epochs.submitted(i * 10L);
        }
        final long oldestKept = newest - RecordingEpochs.RING + 1;
        assertEquals(oldestKept * 10, epochs.resolve(1));
    }

    @Test
    void parkingWaitsForTheOpenRecordingOnly() {
        final List<Long> notified = new ArrayList<>();
        assertFalse(epochs.parkIfOpen(notified::add));
        epochs.begin();
        assertTrue(epochs.parkIfOpen(notified::add));
        assertEquals(List.of(), notified);
        epochs.submitted(5L);
        assertEquals(List.of(5L), notified);
        assertFalse(epochs.parkIfOpen(notified::add));
    }

    @Test
    void followingAnotherSubmitRaisesTheLastPointForGood() {
        epochs.follow(9L);
        assertEquals(9L, epochs.lastSubmitted());
        epochs.begin();
        epochs.submitted(7L);
        assertEquals(9L, epochs.lastSubmitted());
    }

    @Test
    void releaseNeedsASubmittedRecordingAndEndsRecording() {
        epochs.begin();
        assertThrows(IllegalStateException.class, epochs::release);
        epochs.submitted(1L);
        epochs.release();
        assertThrows(IllegalStateException.class, epochs::begin);
    }
}
