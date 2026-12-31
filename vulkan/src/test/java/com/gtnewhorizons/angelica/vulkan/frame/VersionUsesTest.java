package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.FakeTimeline;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionUsesTest {

    private final RecordingEpochs a = new RecordingEpochs();
    private final RecordingEpochs b = new RecordingEpochs();
    private final RecordingUses usesA = new RecordingUses(a);
    private final RecordingUses usesB = new RecordingUses(b);
    private final FakeVersion v = new FakeVersion();
    private final FakeTimeline gpu = new FakeTimeline();
    private final DeferredDestroyQueue queue = new DeferredDestroyQueue();

    private void retire(FakeVersion version) {
        VersionUses.retire(version, queue, version);
    }

    private boolean destroyedAt(long completed) {
        gpu.completed = completed;
        queue.drain(gpu);
        return v.destroyed();
    }

    @Test
    void aReadInOneRecordingAndAWriteInAnotherAreBothSeen() {
        usesA.read(v);
        assertTrue(v.state().usedByFrame);
        assertFalse(v.state().writtenByFrame);
        a.submitted(5L);
        assertFalse(v.state().used);
        assertEquals(5L, v.state().lastUse);
        assertEquals(0L, v.state().lastWrite);

        usesB.write(v);
        a.begin();
        assertTrue(v.state().writtenByFrame, "another recorder's open recording doesn't hide the write");
        assertEquals(5L, v.state().lastUse, "a use that isn't submitted has no point");
        b.submitted(9L);
        assertFalse(v.state().used);
        assertEquals(9L, v.state().lastUse);
        assertEquals(9L, v.state().lastWrite);
    }

    @Test
    void hoistedAccessesAreNotTheFramesAndExpireWithTheirRecording() {
        usesA.markInUploads(v, false);
        assertFalse(v.state().pendingWrite);
        usesA.markInUploads(v, true);
        final UseState open = v.state();
        assertTrue(open.pendingWrite);
        assertTrue(open.used);
        assertFalse(open.usedByFrame, "the frame command buffer doesn't use it");
        assertFalse(open.writtenByFrame);
        a.submitted(3L);
        final UseState submitted = v.state();
        assertFalse(submitted.used);
        assertFalse(submitted.pendingWrite);
        assertEquals(3L, submitted.lastWrite);
        usesA.markInUploads(v, false);
        assertTrue(v.state().used);
        assertFalse(v.state().pendingWrite, "the last recording's write doesn't carry over");
    }

    @Test
    void aReleasedRecordersNodeIsUnlinkedAtTheNextMarkAndItsPointsStay() {
        usesA.write(v);
        a.submitted(8L);
        a.release();
        assertEquals(8L, v.state().lastWrite);
        usesB.read(v);
        assertEquals(1, v.nodes());
        assertEquals(8L, v.state().lastUse);
        assertEquals(8L, v.state().lastWrite);
    }

    @Test
    void anIdleVersionRetiresAtItsLastUse() {
        usesA.markInUploads(v, true);
        a.submitted(10);
        b.begin();
        retire(v);
        assertFalse(destroyedAt(9));
        assertTrue(destroyedAt(10), "an open recording that doesn't use it holds nothing back");
    }

    @Test
    void aVersionTwoOpenRecordingsUseWaitsForBothSubmits() {
        usesA.read(v);
        usesB.markInUploads(v, false);
        retire(v);
        b.submitted(9);
        assertFalse(destroyedAt(20), "A's recording is still open");
        a.submitted(12L);
        assertFalse(destroyedAt(11));
        assertTrue(destroyedAt(12));
    }

    @Test
    void anEarlierSubmittedUseStillCountsWhileTheOpenRecordingUsesTheVersionAgain() {
        usesB.markInUploads(v, true);
        b.submitted(12);
        usesA.read(v);
        retire(v);
        a.submitted(7);
        assertFalse(destroyedAt(11));
        assertTrue(destroyedAt(12));
    }

    @Test
    void onlyARecordingThatAlreadyUsesARetiredVersionMayMarkIt() {
        usesA.read(v);
        retire(v);
        assertTrue(usesA.write(v), "A's recording keeps it alive");
        assertFalse(usesB.read(v));
        assertFalse(usesB.markInUploads(v, false));
        a.submitted(1L);
        assertFalse(usesA.read(v), "A's next recording doesn't");
    }

    @Test
    void aPinHoldsBackDestructionButIsNoUse() {
        assertTrue(VersionUses.pin(v));
        assertFalse(v.state().used);
        VersionUses.unpin(v);
        assertTrue(VersionUses.pin(v));
        usesA.read(v);
        retire(v);
        assertTrue(VersionUses.pin(v), "while something else keeps it alive");
        a.submitted(3L);
        VersionUses.unpin(v);
        assertFalse(destroyedAt(9));
        VersionUses.unpin(v);
        assertFalse(destroyedAt(2));
        assertTrue(destroyedAt(3));
        assertFalse(VersionUses.pin(v));
    }

    private void markEveryWay() {
        assertTrue(usesA.read(v) && usesA.write(v) && usesA.markInUploads(v, true));
    }

    @Test
    void repeatedMarksOfOneRecordingNeedNoLock() throws InterruptedException {
        final CountDownLatch marked = new CountDownLatch(1);
        final CountDownLatch locked = new CountDownLatch(1);
        final TestThreads.Worker recorder = TestThreads.start("recorder", () -> {
            markEveryWay();
            marked.countDown();
            locked.await();
            markEveryWay();
        });
        marked.await();
        synchronized (v) {
            locked.countDown();
            recorder.join();
        }
    }
}
