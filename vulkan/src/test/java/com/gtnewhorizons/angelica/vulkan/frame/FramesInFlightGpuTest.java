package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("vk-rig")
class FramesInFlightGpuTest {

    private static final long FILL_BYTES = 32L << 20;

    @RegisterExtension
    final VkRig rig = new VkRig();

    @Test
    void theCpuRecordsAtMostFramesInFlightAhead() {
        final VkRig.Buf target = rig.buffer(FILL_BYTES);
        final Timeline timeline = rig.recorders().timeline();
        long mostPending = 0L;
        for (int frame = 0; frame < 30; frame++) {
            fillSlowly(target);
            rig.recorders().flush(rig.recorder(), "inside the frame");
            fillSlowly(target);
            rig.recorders().rollFrame();
            mostPending = Math.max(mostPending, timeline.submitted() - timeline.completed());
        }
        assertTrue(mostPending <= 2L * (RenderBackend.MAX_FRAMES_IN_FLIGHT - 1), mostPending + " submits pending after a roll");
        assumeTrue(rig.gpuWaits() > 0, "the CPU never had to wait");
    }

    private void fillSlowly(VkRig.Buf target) {
        for (int i = 0; i < 8; i++) {
            rig.fill(rig.recorder(), target, i);
        }
    }

    @Test
    void finishWaitsForItsOwnSubmitAndDestroysWhatIsIdleThen() {
        final VkRig.Buf target = rig.buffer(FILL_BYTES);
        fillSlowly(target);
        rig.recorders().retire(target, target);
        rig.recorders().finish();
        final Timeline timeline = rig.recorders().timeline();
        assertEquals(timeline.submitted(), timeline.completed());
        assertEquals(1, rig.gpuWaits());
        assertEquals(1, target.destroys());
    }

    @Test
    void aRetiredBufferIsDestroyedOnceAfterTheGpuPassedItsLastUse() {
        final VkRig.Buf target = rig.buffer(FILL_BYTES);
        final Recorder r = rig.recorder();
        fillSlowly(target);
        final long[] lastUse = new long[1];
        final List<Boolean> passed = new ArrayList<>();
        rig.recorders().retire(target, () -> {
            passed.add(rig.recorders().timeline().completed() >= lastUse[0]);
            target.destroy();
        });
        lastUse[0] = rig.recorders().flush(r, "last use");
        for (int frame = 0; frame < 4; frame++) {
            rig.recorders().rollFrame();
        }
        assertEquals(List.of(true), passed);
    }

    @ParameterizedTest(name = "the recording''s use is tracked: {0}")
    @ValueSource(booleans = {true, false})
    void aRetiredBufferOutlivesAnotherThreadsOpenRecording(boolean tracked) throws Exception {
        final VkRig.Buf target = rig.buffer(1 << 20);
        final VkRig.Buf used = tracked ? target : rig.buffer(1 << 20);
        final CountDownLatch recorded = new CountDownLatch(1);
        final CountDownLatch submit = new CountDownLatch(1);
        rig.recorder();
        final TestThreads.Worker other = TestThreads.start("still recording", () -> {
            rig.fill(rig.recorder(), used, 1);
            recorded.countDown();
            assertTrue(submit.await(10, TimeUnit.SECONDS));
            rig.recorders().releaseCurrent();
        });
        try {
            assertTrue(recorded.await(10, TimeUnit.SECONDS));
            if (tracked) rig.recorders().retire(target, target);
            else rig.recorders().retireAfterOpenRecordings(target);
            drain();
            assertEquals(0, target.destroys(), "destroyed while a recording was open");
        } finally {
            submit.countDown();
            other.join();
        }
        drain();
        assertEquals(1, target.destroys());
    }

    private void drain() {
        rig.recorders().waitFor(rig.recorders().submittedPoint());
        rig.recorders().rollFrame();
    }

    @Test
    void shutdownSubmitsWhatIsRecordedDestroysWhatIsRetiredAndRunsOnce() {
        final Recorders recorders = rig.recorders();
        final VkRig.Buf target = rig.buffer(256);
        rig.fill(rig.recorder(), target, 1);
        recorders.retire(target, target);
        rig.shutdownRecorders();
        assertEquals(1L, recorders.timeline().submitted());
        assertEquals(1, target.destroys());
        assertTrue(recorders.shutdown());
    }

    @Test
    void shutdownLeavesALiveThreadsRecorderAndRejectsItsWork() throws Exception {
        final VkRig.Buf used = rig.buffer(1 << 20);
        final Recorders recorders = rig.recorders();
        final CountDownLatch recorded = new CountDownLatch(1);
        final CountDownLatch shutDown = new CountDownLatch(1);
        rig.recorder();
        final TestThreads.Worker late = TestThreads.start("late", () -> {
            final Recorder r = recorders.current();
            rig.fill(r, used, 1);
            recorded.countDown();
            assertTrue(shutDown.await(10, TimeUnit.SECONDS));
            assertNamesThread(() -> recorders.flush(r, "too late"));
            assertNamesThread(recorders::current);
            r.destroy();
        });
        try {
            assertTrue(recorded.await(10, TimeUnit.SECONDS));
            recorders.retire(used, used);
            assertFalse(rig.shutdownRecorders());
            assertEquals(0, used.destroys(), "destroyed while a live thread's recording uses it");
        } finally {
            shutDown.countDown();
            late.join();
        }
        recorders.timeline().destroy();
    }

    private static void assertNamesThread(Executable call) {
        final String message = assertThrows(IllegalStateException.class, call).getMessage();
        assertTrue(message.contains("'" + Thread.currentThread().getName() + "'"), message);
    }

    private record Layer(String name, List<String> calls) implements RecorderLayer {
        @Override
        public void rolled(RecordingEpochs epochs) {
            assertFalse(epochs.isOpen());
            calls.add(name + " rolled on " + Thread.currentThread().getName());
        }

        @Override
        public void destroy() {
            calls.add(name + " destroyed");
        }
    }

    @Test
    void layersRollInOrderAndAReleaseDestroysThemInReverseAfterTheLastSubmit() throws Exception {
        final VkRig.Buf target = rig.buffer(64 << 10);
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        rig.recorders();
        TestThreads.run("owner", () -> {
            final Recorder r = rig.recorder();
            r.addLayer(new Layer("first", calls));
            r.addLayer(new Layer("second", calls));
            rig.fill(r, target, 1);
            rig.recorders().flush(r, "end of an operation");
            r.serveRequests();
            rig.fill(r, target, 2);
            rig.recorders().releaseCurrent();
        });
        final List<String> rolled = List.of("first rolled on owner", "second rolled on owner");
        assertEquals(rolled, calls);
        drain();
        assertEquals(List.of(rolled.get(0), rolled.get(1), "second destroyed", "first destroyed"), calls);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aServedRequestSubmitsOnceAndRollsOnlyAThreadThatDoesNotPresent(boolean presents) {
        final VkRig.Buf target = rig.buffer(64 << 10);
        final Recorder r = rig.recorder();
        if (presents) rig.recorders().rollFrame();
        final List<String> calls = new ArrayList<>();
        r.addLayer(new Layer("layer", calls));
        final Timeline timeline = rig.recorders().timeline();
        final long before = timeline.submitted();
        rig.fill(r, target, 1);
        r.requestFlush();
        for (int operation = 0; operation < 5; operation++) {
            r.serveRequests();
            rig.fill(r, target, operation);
        }
        assertEquals(before + 1, timeline.submitted());
        assertEquals(presents ? 0 : 1, calls.size());
    }
}
