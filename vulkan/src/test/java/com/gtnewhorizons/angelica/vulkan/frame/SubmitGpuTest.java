package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.FakeLoss;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import com.gtnewhorizons.angelica.vulkan.window.LogLines;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL32;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkQueue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class SubmitGpuTest {

    private static final long MIB = 1L << 20;
    private static final long FENCE_TIMEOUT_NANOS = 5_000_000_000L;

    @RegisterExtension
    final VkRig rig = new VkRig();

    private final GlSyncTable syncs = new GlSyncTable();

    private final class Producer implements AutoCloseable {
        private final AtomicBoolean stop = new AtomicBoolean();
        private final TestThreads.Worker worker;
        private volatile long fence;

        Producer(VkRig.Buf target, int first, BooleanSupplier maySubmit) throws InterruptedException {
            final CountDownLatch fenced = new CountDownLatch(1);
            worker = TestThreads.start("producer", () -> {
                final Recorder r = rig.recorder();
                rig.upload(r, target, first);
                fence = syncs.fence(r);
                fenced.countDown();
                while (!stop.get()) {
                    if (maySubmit.getAsBoolean()) r.serveRequests();
                    Thread.onSpinWait();
                }
                rig.recorders().releaseCurrent();
            });
            assertTrue(fenced.await(10, TimeUnit.SECONDS));
        }

        @Override
        public void close() throws InterruptedException {
            stop.set(true);
            worker.join();
        }
    }

    private static final class Blocked implements BooleanSupplier {
        private final Thread waiter = Thread.currentThread();
        private volatile boolean expected;

        @Override
        public boolean getAsBoolean() {
            return expected && waiter.getState() == Thread.State.TIMED_WAITING;
        }
    }

    private void clientWaitSignals(long fence, Recorder r) {
        final int result = syncs.clientWait(fence, 0, FENCE_TIMEOUT_NANOS, r, rig.recorders());
        assertTrue(result == GL32.GL_CONDITION_SATISFIED || result == GL32.GL_ALREADY_SIGNALED, "clientWait returned " + result);
    }

    private static void joinAll(List<TestThreads.Worker> workers) {
        assertAll(workers.stream().map(worker -> (Executable) worker::join));
    }

    @Test
    void aPollDoesNotMoveToTheNextFrameSlot() {
        final Recorder r = rig.recorder();
        final long frame = r.frameNumber();
        rig.fill(r, rig.buffer(MIB), 1);
        final long fence = syncs.fence(r);
        for (int i = 0; i < 2; i++) {
            syncs.clientWait(fence, 0, 0L, r, rig.recorders());
        }
        assertFalse(r.epochs().isOpen(), "the second poll submits");
        assertEquals(frame, r.frameNumber());
    }

    @Test
    void afterACheckpointASubmitStillMovesToTheNextFrameSlot() {
        final VkRig.Buf buffer = rig.buffer(4096L);
        final Recorder r = rig.recorder();
        rig.recorders().rollCheckpoint();
        final long frame = r.frameNumber();
        rig.fill(r, buffer, 1);
        rig.recorders().flush(r, "test");
        r.serveRequests();
        assertEquals(frame + 1L, r.frameNumber());
    }

    @Test
    void uploadsPastTheRingCapAllArrive() {
        final int pieces = (int) (StreamingRing.MAX_BYTES / MIB) + 16;
        final VkRig.Buf target = rig.buffer(pieces * MIB);
        final Recorder r = rig.recorder();
        for (int i = 0; i < 4 * pieces; i++) {
            r.serveRequests();
            final int piece = i % pieces;
            rig.upload(r, target, piece * MIB, VkRig.ramp(piece << 18, MIB));
        }
        final long staged = rig.allocations().bytes(MemoryClass.STAGING);
        assertTrue(staged <= StreamingRing.MAX_BYTES + StreamingRing.CHUNK_BYTES, "capacity " + staged);
        assertArrayEquals(VkRig.ramp(0, target.size()), rig.words(target));
    }

    @Test
    void twelveThreadsRecordingAtOnceEachReadTheirOwnData() throws Exception {
        final int threads = 12;
        final long size = 16 << 10;
        final CyclicBarrier allRecording = new CyclicBarrier(threads);
        final AtomicInteger running = new AtomicInteger(threads);
        final List<TestThreads.Worker> workers = new ArrayList<>();
        rig.recorder();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            workers.add(TestThreads.start("recorder-" + t, () -> {
                try {
                    final VkRig.Buf own = rig.buffer(size);
                    final VkRig.Buf copy = rig.buffer(size);
                    for (int i = 0; i < 20; i++) {
                        final Recorder r = rig.recorder();
                        r.serveRequests();
                        rig.upload(r, own, id * 10_000 + i);
                        if (i == 0) allRecording.await(10, TimeUnit.SECONDS);
                        rig.copy(r, own, copy);
                        assertArrayEquals(VkRig.ramp(id * 10_000 + i, size), rig.words(copy), "iteration " + i);
                    }
                    if (id % 2 == 0) rig.recorders().releaseCurrent();
                } finally {
                    running.decrementAndGet();
                }
            }));
        }
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (running.get() > 0 && System.nanoTime() < deadline) {
            rig.recorders().rollFrame();
        }
        joinAll(workers);
    }

    @Test
    void theFrameRollAsksOtherThreadsToSubmit() throws Exception {
        final VkRig.Buf target = rig.buffer(64 << 10);
        final CountDownLatch uploaded = new CountDownLatch(1);
        final CountDownLatch submitted = new CountDownLatch(1);
        final AtomicBoolean stop = new AtomicBoolean();
        rig.recorder();
        final TestThreads.Worker loader = TestThreads.start("never flushes", () -> {
            final Recorder r = rig.recorder();
            rig.upload(r, target, 13);
            uploaded.countDown();
            while (r.epochs().isOpen() && !stop.get()) {
                r.serveRequests();
            }
            submitted.countDown();
        });
        try {
            assertTrue(uploaded.await(10, TimeUnit.SECONDS));
            rig.recorders().rollFrame();
            assertTrue(submitted.await(5, TimeUnit.SECONDS), "nobody asked it to submit");
            assertArrayEquals(VkRig.ramp(13, target.size()), rig.words(target));
        } finally {
            stop.set(true);
            loader.join();
        }
    }

    @Test
    void aFenceTakenWhileAloneIsSubmittedWhenItsThreadCreatesASharedContext() throws Exception {
        final Recorder r = rig.recorder();
        rig.fill(r, rig.buffer(MIB), 1);
        final long fence = syncs.fence(r);
        rig.recorders().sharedContextCreated();
        TestThreads.run("shared context", () -> {
            clientWaitSignals(fence, rig.recorder());
            rig.recorders().releaseCurrent();
        });
        rig.recorders().sharedContextDestroyed();
    }

    @Test
    void waitSyncReturnsWhenTheOtherThreadHasSubmitted() throws Exception {
        final VkRig.Buf from = rig.buffer(4 * MIB);
        final VkRig.Buf to = rig.buffer(4 * MIB);
        for (int word = 0; word < 500; word += 100) {
            final Blocked blocked = new Blocked();
            try (Producer producer = new Producer(from, word, blocked)) {
                final Recorder r = rig.recorder();
                blocked.expected = true;
                assertTrue(syncs.waitSync(producer.fence, r));
                rig.copy(r, from, to);
                assertArrayEquals(VkRig.ramp(word, to.size()), rig.words(to), "first word " + word);
            }
            rig.recorders().rollFrame();
            rig.recorders().releaseCurrent();
        }
    }

    @Test
    void anIdleThreadsFenceTimesOutUntilThatThreadSubmitsIt() throws Exception {
        final AtomicBoolean maySubmit = new AtomicBoolean();
        try (Producer producer = new Producer(rig.buffer(256), 1, maySubmit::get)) {
            final Recorder r = rig.recorder();
            for (long timeout : new long[] {0L, 30_000_000L}) {
                assertEquals(GL32.GL_TIMEOUT_EXPIRED, syncs.clientWait(producer.fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, timeout, r, rig.recorders()));
            }
            maySubmit.set(true);
            clientWaitSignals(producer.fence, r);
        }
    }

    private void keepTheGpuBusy(Recorder r) {
        final VkRig.Buf buffer = rig.buffer(64 * MIB);
        for (int i = 0; i < 32; i++) {
            rig.fill(r, buffer, i);
        }
    }

    @Test
    void aTimeoutAboveTheSignedRangeWaitsWithoutALimit() {
        final Recorder r = rig.recorder();
        keepTheGpuBusy(r);
        assertEquals(GL32.GL_CONDITION_SATISFIED, syncs.clientWait(syncs.fence(r), 0, -1L, r, rig.recorders()));
    }

    @Test
    void aFenceTakenAfterAWaitSignalsNoEarlierThanTheOneWaitedFor() throws Exception {
        final Recorder r = rig.recorder();
        final long[] fence = new long[1];
        TestThreads.run("busy", () -> {
            final Recorder other = rig.recorder();
            keepTheGpuBusy(other);
            fence[0] = syncs.fence(other);
            rig.recorders().releaseCurrent();
        });
        final long point = rig.recorders().submittedPoint();
        assertTrue(syncs.waitSync(fence[0], r));
        clientWaitSignals(syncs.fence(r), r);
        assertTrue(rig.recorders().timeline().isComplete(point));
    }

    @Test
    void aWaitForAThreadThatDiesMeanwhileSubmitsItsFence() throws Exception {
        final Blocked blocked = new Blocked();
        final long[] fence = new long[1];
        final CountDownLatch fenced = new CountDownLatch(1);
        final TestThreads.Worker dying = TestThreads.start("dies", () -> {
            final Recorder own = rig.recorder();
            rig.upload(own, rig.buffer(256), 1);
            fence[0] = syncs.fence(own);
            fenced.countDown();
            while (!blocked.getAsBoolean()) {
                Thread.onSpinWait();
            }
        });
        assertTrue(fenced.await(10, TimeUnit.SECONDS));
        blocked.expected = true;
        clientWaitSignals(fence[0], rig.recorder());
        dying.join();
    }

    @Test
    void aWaitForAFenceThatIsNeverSubmittedGoesOnWithAWarning() throws Exception {
        try (Producer producer = new Producer(rig.buffer(256), 1, () -> false)) {
            final Recorder r = rig.recorder();
            final List<String> warnings = LogLines.of(Level.WARN, () -> assertTrue(syncs.waitSync(producer.fence, r)));
            assertEquals(1, warnings.size(), warnings::toString);
            assertTrue(warnings.getFirst().contains("'producer'"), warnings::toString);
        }
    }

    @Test
    void aRecordingThatCannotBeEndedIsDroppedAndTheNextOneWorks() {
        final VkRig.Buf target = rig.buffer(64 << 10);
        final Recorder r = rig.recorder();
        rig.upload(r, target, 1);
        r.commands().pendingClear(new CommandRecorder.PendingClear() {
            @Override
            public boolean covers(TrackedImage image) {
                return true;
            }

            @Override
            public boolean record(TrackedImage image) {
                throw new AssertionError("the clear of a dropped recording");
            }
        });
        r.commands().renderingBegan(() -> { throw new UnsupportedOperationException("cannot end"); });
        assertThrows(UnsupportedOperationException.class, () -> rig.recorders().flush(r, "fails"));
        assertFalse(r.epochs().isOpen());
        assertFalse(r.commands().hasPendingClear());
        rig.upload(r, target, 2);
        assertArrayEquals(VkRig.ramp(2, target.size()), rig.words(target));
    }

    @Test
    void nothingIsSubmittedAfterAFailedSubmit() {
        final VkQueue real = rig.device().graphicsQueue();
        final FakeDriver refusing = new FakeDriver();
        refusing.fail("QueueSubmit2", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        final Recorder r = rig.recorder();
        rig.upload(r, rig.buffer(256), 1);
        Reflect.set(rig.device(), "graphicsQueue", new VkQueue(real.address(), refusing.device()));
        try {
            assertThrows(VulkanException.class, () -> rig.recorders().flush(r, "refused"));
        } finally {
            Reflect.set(rig.device(), "graphicsQueue", real);
        }
        rig.upload(r, rig.buffer(256), 1);
        final String message = assertThrows(IllegalStateException.class, () -> rig.recorders().flush(r, "too late")).getMessage();
        assertTrue(message.contains("an earlier submit failed"), message);
    }

    @Test
    void everySubmitAfterALostDeviceFailsWithTheFirstErrorAsItsCause() throws Exception {
        final VkQueue real = rig.device().graphicsQueue();
        final FakeDriver lost = new FakeDriver();
        lost.fail("QueueSubmit2", VK10.VK_ERROR_DEVICE_LOST);
        final VkRig.Buf buffer = rig.buffer(256L);
        final Recorder r = rig.recorder();
        rig.fill(r, buffer, 1);
        FakeLoss.begin(rig.device());
        Reflect.set(rig.device(), "graphicsQueue", new VkQueue(real.address(), lost.device()));
        final GpuDeviceLostError first;
        try {
            first = assertThrows(GpuDeviceLostError.class, () -> rig.recorders().flush(r, "lost"));
        } finally {
            Reflect.set(rig.device(), "graphicsQueue", real);
            FakeLoss.end(rig.device());
        }
        rig.fill(r, buffer, 2);
        assertSame(first, assertThrows(GpuDeviceLostError.class, () -> rig.recorders().flush(r, "too late")).getCause());
        TestThreads.run("another", () -> {
            final Recorder other = rig.recorder();
            rig.fill(other, buffer, 3);
            assertSame(first, assertThrows(GpuDeviceLostError.class, () -> rig.recorders().flush(other, "too late")).getCause());
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void twoThreadsWaitingOnEachOthersFencesBothProceed(boolean onTheClient) {
        final VkRig.Buf[] sources = {rig.buffer(MIB), rig.buffer(MIB)};
        final VkRig.Buf[] copies = {rig.buffer(MIB), rig.buffer(MIB)};
        final long[] fences = new long[2];
        final CyclicBarrier bothFenced = new CyclicBarrier(2);
        rig.recorders();
        final List<TestThreads.Worker> workers = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            final int id = t;
            workers.add(TestThreads.start("waiter-" + t, () -> {
                final Recorder r = rig.recorder();
                rig.upload(r, sources[id], 500 * id);
                fences[id] = syncs.fence(r);
                bothFenced.await(10, TimeUnit.SECONDS);
                if (onTheClient) clientWaitSignals(fences[1 - id], r);
                else assertTrue(syncs.waitSync(fences[1 - id], r));
                rig.copy(r, sources[1 - id], copies[id]);
                rig.recorders().releaseCurrent();
            }));
        }
        joinAll(workers);
        for (int id = 0; id < 2; id++) {
            assertArrayEquals(VkRig.ramp(500 * (1 - id), MIB), rig.words(copies[id]), "thread " + id);
        }
    }

    @Test
    void twoRecordersThatWaitForEachOtherBothSubmit() throws InterruptedException {
        final Recorder r = rig.recorder();
        rig.upload(r, rig.buffer(256), 1);
        final long epoch = r.epochs().openEpoch();
        final long[] theirs = new long[1];
        final Recorder[] otherRecorder = new Recorder[1];
        final CountDownLatch recorded = new CountDownLatch(1);
        final TestThreads.Worker other = TestThreads.start("other", () -> {
            final Recorder own = rig.recorder();
            rig.upload(own, rig.buffer(256), 2);
            theirs[0] = own.epochs().openEpoch();
            otherRecorder[0] = own;
            recorded.countDown();
            assertTrue(own.awaitSubmit(r, epoch));
            rig.recorders().releaseCurrent();
        });
        assertTrue(recorded.await(10, TimeUnit.SECONDS));
        assertTrue(r.awaitSubmit(otherRecorder[0], theirs[0]));
        r.serveRequests();
        other.join();
    }

    @Test
    void aWriteIsOrderedAfterAnotherThreadsReadSubmittedBeforeIt() throws Exception {
        final VkRig.Buf shared = rig.buffer(MIB);
        final VkRig.Buf seen = rig.buffer(MIB);
        final Recorder r = rig.recorder();
        rig.upload(r, shared, 1);
        rig.recorders().finish();
        assertTrue(r.uses().write(shared));
        VK10.vkCmdFillBuffer(r.commands().outsideRendering(), shared.handle(), 0L, VK10.VK_WHOLE_SIZE, 2);
        TestThreads.run("reader", () -> {
            final Recorder other = rig.recorder();
            assertTrue(other.uses().read(shared));
            assertTrue(other.uses().write(seen));
            VkRig.copy(other.commands(), shared.handle(), 0L, seen.handle(), 0L, MIB);
            rig.recorders().releaseCurrent();
        });
        BarrierBatch.afterCopies(r.commands().cmd());
        final int[] twos = new int[(int) (MIB >> 2)];
        Arrays.fill(twos, 2);
        assertArrayEquals(VkRig.ramp(1, MIB), rig.words(seen), "what the reader saw");
        assertArrayEquals(twos, rig.words(shared));
    }
}
