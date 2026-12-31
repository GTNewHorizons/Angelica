package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeferredDestroyQueueTest {

    private final DeferredDestroyQueue queue = new DeferredDestroyQueue();
    private final List<String> destroyed = new ArrayList<>();
    private final FakeTimeline gpu = new FakeTimeline();

    private void retire(String name, long point) {
        queue.retire(point, () -> destroyed.add(name));
    }

    private List<String> drainAt(long completed) {
        gpu.completed = completed;
        queue.drain(gpu);
        return destroyed;
    }

    @Test
    void anEntryRunsOnceTheTimelineReachesItsPoint() {
        retire("a", 2);
        retire("b", 5);
        retire("c", 2);
        assertEquals(List.of(), drainAt(1));
        assertEquals(List.of("a", "c"), drainAt(4), "in retirement order, past the entry that isn't due");
        assertEquals(List.of("a", "c", "b"), drainAt(5));
        assertEquals(List.of("a", "c", "b"), drainAt(9));
    }

    @Test
    void drainAllAlsoRunsWhatADestroyRetires() {
        queue.retire(50L, () -> {
            destroyed.add("outer");
            retire("inner", 60);
        });
        queue.drainAll();
        assertEquals(List.of("outer", "inner"), destroyed);
    }

    @Test
    void everyEntryRunsOnceWithThreadsRetiringAndDraining() throws InterruptedException {
        final int threads = 4;
        final int perThread = 20_000;
        final AtomicInteger[] runs = new AtomicInteger[threads * perThread];
        for (int i = 0; i < runs.length; i++) {
            runs[i] = new AtomicInteger();
        }
        gpu.completed = 1;
        final List<TestThreads.Worker> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            workers.add(TestThreads.start("retirer-" + t, () -> {
                for (int i = 0; i < perThread; i++) {
                    queue.retire(i % 64 == 0 ? 2 : 1, runs[base + i]::incrementAndGet);
                    queue.drain(gpu);
                }
            }));
        }
        for (TestThreads.Worker w : workers) {
            w.join();
        }
        queue.drainAll();
        int once = 0;
        for (AtomicInteger r : runs) {
            if (r.get() == 1) once++;
        }
        assertEquals(runs.length, once);
    }
}
