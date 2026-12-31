package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Timeout(60)
class PipelineStoreBackgroundTest {

    private static final long KEY = 1000L;
    private static final long AHEAD = 7L;
    private static final long IN_DRAW = 9L;
    private static final long LONGEST_PAUSE_NANOS = Reflect.<Long>getStatic(PipelineStore.class, "LONGEST_PAUSE_NANOS");
    private static final long GIVE_UP_NANOS = 10L * LONGEST_PAUSE_NANOS;

    private final PipelineStore store = new PipelineStore(null);
    private final int workers = Reflect.<ThreadPoolExecutor>get(store, "workers").getCorePoolSize();
    private final ProgramObject program = new ProgramObject();
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger built = new AtomicInteger();
    private final Set<Thread> builders = ConcurrentHashMap.newKeySet();

    @AfterEach
    void tearDown() {
        release.countDown();
        store.stopBackground();
    }

    private long blocked(CountDownLatch started) {
        builders.add(Thread.currentThread());
        started.countDown();
        try {
            release.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        built.incrementAndGet();
        return AHEAD;
    }

    private void occupyWorkers() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            store.start(i + 1, program, () -> () -> blocked(started));
        }
        started.await();
    }

    private long draw(long key, LongSupplier ahead) {
        return store.start(key, program, () -> ahead) ? PipelineStore.LEFT_OUT : store.getOrBuild(key, () -> IN_DRAW);
    }

    static void awaitWorkers(PipelineStore store) throws InterruptedException {
        for (boolean busy = true; busy; Thread.sleep(1L)) {
            synchronized (store) {
                busy = !Reflect.<Map<?, ?>>get(store, "jobs").isEmpty();
            }
        }
    }

    @Test
    void aDrawIsLeftOutUntilItsPipelineIsBuiltOnce() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        assertEquals(PipelineStore.LEFT_OUT, draw(KEY, () -> blocked(started)));
        started.await();
        assertTrue(store.start(KEY, program, () -> fail("started twice")));
        release.countDown();
        awaitWorkers(store);
        assertEquals(AHEAD, store.find(KEY));
        assertEquals(1, built.get());
    }

    @Test
    void aDrawThatMustWaitTakesAQueuedJobOver() throws InterruptedException {
        occupyWorkers();
        store.start(KEY, program, () -> built::incrementAndGet);
        assertEquals(IN_DRAW, store.getOrBuild(KEY, () -> IN_DRAW));
        release.countDown();
        awaitWorkers(store);
        assertEquals(workers, built.get());
    }

    @ParameterizedTest(name = "of another draw: {0}")
    @ValueSource(booleans = {false, true})
    void aDrawThatMustWaitGetsTheRunningBuild(boolean ofAnotherDraw) throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        if (ofAnotherDraw) TestThreads.start("first draw", () -> store.getOrBuild(KEY, () -> blocked(started)));
        else store.start(KEY, program, () -> () -> blocked(started));
        started.await();
        final TestThreads.Worker draw = TestThreads.start("draw", () -> assertEquals(AHEAD, store.getOrBuild(KEY, () -> fail("built twice")))).awaitBlocked();
        release.countDown();
        draw.join();
    }

    @Test
    void aFailedBuildGoesBackToTheDraw() throws InterruptedException {
        assertEquals(PipelineStore.LEFT_OUT, draw(KEY, () -> 0L));
        awaitWorkers(store);
        assertEquals(IN_DRAW, draw(KEY, () -> AHEAD));
    }

    @Test
    void aReleaseWaitsForTheRunningBuildOfItsProgramAndDropsQueuedOnes() throws InterruptedException {
        occupyWorkers();
        store.start(KEY, program, () -> built::incrementAndGet);
        final TestThreads.Worker releasing = TestThreads.start("release", () -> store.releaseProgram(program)).awaitBlocked();
        release.countDown();
        releasing.join();
        awaitWorkers(store);
        assertEquals(workers, built.get());
    }

    @Test
    void releasingManyProgramsOnlyWaitsForBuildsThatRanBefore() throws InterruptedException {
        occupyWorkers();
        final ProgramObject[] programs = new ProgramObject[200];
        for (int i = 0; i < programs.length; i++) {
            programs[i] = new ProgramObject();
            store.start(KEY + i, programs[i], () -> built::incrementAndGet);
        }
        final TestThreads.Worker first = TestThreads.start("release", () -> store.releaseProgram(program)).awaitBlocked();
        TimeUnit.NANOSECONDS.sleep(LONGEST_PAUSE_NANOS);
        release.countDown();
        first.join();
        long longestGap = 0L;
        for (int i = 0; i < programs.length; i++) {
            final long before = System.nanoTime();
            if (i == programs.length / 2) Thread.sleep(5L);
            store.releaseProgram(programs[i]);
            longestGap = Math.max(longestGap, System.nanoTime() - before);
        }
        assumeTrue(longestGap < TimeUnit.MILLISECONDS.toNanos(50L), "the machine stalled between two releases");
        assertEquals(workers, built.get());
    }

    private void assertBuiltInSpiteOf(Runnable disturbance) throws InterruptedException {
        assertEquals(PipelineStore.LEFT_OUT, draw(KEY, () -> AHEAD));
        for (final long start = System.nanoTime(); store.find(KEY) == 0L && System.nanoTime() - start < GIVE_UP_NANOS; Thread.sleep(2L)) {
            disturbance.run();
        }
        assertEquals(AHEAD, store.find(KEY));
    }

    @Test
    void releasesWithoutEndDoNotKeepADrawInvisible() throws InterruptedException {
        store.releaseProgram(program);
        assertBuiltInSpiteOf(() -> store.releaseProgram(new ProgramObject()));
    }

    @Test
    void anInterruptedWorkerKeepsItsBuild() throws InterruptedException {
        occupyWorkers();
        release.countDown();
        awaitWorkers(store);
        store.releaseProgram(program);
        assertBuiltInSpiteOf(() -> builders.forEach(Thread::interrupt));
    }

    @Test
    void stoppingDropsABuildThatWaitsForTheEndOfAReleasePause() throws InterruptedException {
        store.releaseProgram(program);
        store.start(KEY, program, () -> built::incrementAndGet);
        final ThreadPoolExecutor pool = Reflect.get(store, "workers");
        while (pool.getActiveCount() == 0 && built.get() == 0) Thread.sleep(1L);
        store.stopBackground();
        assertEquals(0, built.get());
    }

    @Test
    void stoppingJoinsRunningBuilds() throws InterruptedException {
        occupyWorkers();
        final TestThreads.Worker stopping = TestThreads.start("stop", store::stopBackground).awaitBlocked();
        release.countDown();
        stopping.join();
        assertEquals(IN_DRAW, draw(KEY, () -> AHEAD));
    }
}
