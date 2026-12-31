package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.FakeTimeline;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionUsesThreadingTest {

    private static final int RECORDERS = 6;
    private static final int RECORDINGS = 20_000;

    private final AtomicLong clock = new AtomicLong();
    private final AtomicLong floor = new AtomicLong();
    private final AtomicBoolean done = new AtomicBoolean();
    private final CountDownLatch running = new CountDownLatch(1);
    private final List<TestThreads.Worker> recorders = new ArrayList<>();

    private void submit(RecordingEpochs epochs) {
        final long value = clock.incrementAndGet();
        epochs.submitted(value);
        floor.accumulateAndGet(value, Math::max);
    }

    private void joinRecorders() throws InterruptedException {
        try {
            for (TestThreads.Worker w : recorders) {
                w.join();
            }
        } finally {
            done.set(true);
        }
    }

    @Test
    void concurrentFirstMarksLoseNoNode() throws Exception {
        final FakeVersion[] versions = new FakeVersion[5_000];
        for (int i = 0; i < versions.length; i++) {
            versions[i] = new FakeVersion();
        }
        final CyclicBarrier start = new CyclicBarrier(RECORDERS);
        for (int r = 0; r < RECORDERS; r++) {
            recorders.add(TestThreads.start("recorder-" + r, () -> {
                final RecordingUses uses = new RecordingUses(new RecordingEpochs());
                start.await();
                for (FakeVersion v : versions) {
                    uses.read(v);
                }
            }));
        }
        joinRecorders();
        for (FakeVersion v : versions) {
            assertEquals(RECORDERS, v.nodes());
        }
    }

    @Test
    void releasedRecordersAreUnlinkedUnderRecordersThatKeepMarking() throws Exception {
        final FakeVersion v = new FakeVersion();
        final TestThreads.Worker reader = TestThreads.start("reader", () -> {
            final UseState state = new UseState();
            while (!done.get()) {
                final long submitted = floor.get();
                VersionUses.read(v, state);
                final long lastUse = state.lastUse;
                assertTrue(lastUse >= submitted, () -> "submitted at " + submitted + ", read " + lastUse);
                assertEquals(state.lastUse, state.lastWrite, "every use is a write");
                running.countDown();
            }
        });
        for (int r = 0; r < RECORDERS; r++) {
            final boolean churns = r % 2 == 0;
            recorders.add(TestThreads.start((churns ? "churning-" : "steady-") + r, () -> {
                RecordingEpochs epochs = new RecordingEpochs();
                RecordingUses uses = new RecordingUses(epochs);
                running.await();
                for (int i = 0; i < RECORDINGS; i++) {
                    uses.write(v);
                    submit(epochs);
                    if (!churns) continue;
                    epochs.release();
                    epochs = new RecordingEpochs();
                    uses = new RecordingUses(epochs);
                }
            }));
        }
        joinRecorders();
        reader.join();
        new RecordingUses(new RecordingEpochs()).read(v);
        assertEquals(RECORDERS / 2 + 1, v.nodes(), "one node per live recorder");
        assertEquals(clock.get(), v.state().lastUse);
    }

    private static final class Slot {
        volatile FakeVersion current = new FakeVersion();
    }

    @Test
    void aReplacedVersionOutlivesEveryRecordingThatMarkedIt() throws Exception {
        final Slot slot = new Slot();
        final FakeTimeline gpu = new FakeTimeline();
        gpu.completed = Long.MAX_VALUE;
        final DeferredDestroyQueue queue = new DeferredDestroyQueue();
        for (int r = 0; r < RECORDERS; r++) {
            recorders.add(TestThreads.start("recorder-" + r, () -> {
                final RecordingEpochs epochs = new RecordingEpochs();
                final RecordingUses uses = new RecordingUses(epochs);
                running.await();
                for (int i = 0; i < RECORDINGS; i++) {
                    FakeVersion v = slot.current;
                    while (!uses.read(v)) {
                        v = slot.current;
                    }
                    for (int spin = 0; spin < 8; spin++) {
                        assertFalse(v.destroyed(), "destroyed while an open recording uses it");
                        Thread.onSpinWait();
                    }
                    submit(epochs);
                }
            }));
        }
        final List<FakeVersion> retired = new ArrayList<>();
        final TestThreads.Worker replacer = TestThreads.start("replacer", () -> {
            while (!done.get()) {
                final FakeVersion old = slot.current;
                slot.current = new FakeVersion();
                VersionUses.retire(old, queue, old);
                retired.add(old);
                queue.drain(gpu);
                running.countDown();
            }
        });
        joinRecorders();
        replacer.join();
        queue.drainAll();
        for (FakeVersion v : retired) {
            assertEquals(1, v.destroys.get());
        }
    }
}
