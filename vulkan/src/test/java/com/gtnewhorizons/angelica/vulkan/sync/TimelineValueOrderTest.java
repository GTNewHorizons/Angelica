package com.gtnewhorizons.angelica.vulkan.sync;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineValueOrderTest {

    @Test
    void completedNeverGoesBackwardsWhileThreadsObserveOutOfOrder() throws InterruptedException {
        final Timeline timeline = Reflect.allocate(Timeline.class);
        final int writers = 4;
        final long perWriter = 20_000L;
        final List<TestThreads.Worker> workers = new ArrayList<>();
        for (int t = 0; t < writers; t++) {
            final int offset = t;
            workers.add(TestThreads.start("observer-" + t, () -> {
                long seen = 0L;
                for (long value = offset; value < perWriter * writers; value += writers) {
                    Reflect.invoke(timeline, "observed", new Class<?>[] {long.class}, value);
                    final long now = timeline.knownCompleted();
                    assertTrue(now >= seen && now >= value, "completed " + now + " after " + seen);
                    seen = now;
                }
            }));
        }
        for (TestThreads.Worker worker : workers) {
            worker.join();
        }
        assertEquals(writers * perWriter - 1, timeline.knownCompleted());
        assertTrue(timeline.waitFor(10L, 0L), "a reached value needs no device");
    }
}
