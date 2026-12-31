package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads.Worker;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@Timeout(30)
class BuildTableTest {

    private static final long SHARED = 0L;
    private static final long PROGRAM = 1L;
    private static final long OTHER_PROGRAM = 2L;
    private static final LongSupplier NEVER = () -> { throw new AssertionError("built again"); };

    private final BuildTable table = new BuildTable();
    private final CountDownLatch building = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    private static PipelineKey key(long program, int variant) {
        final PipelineKey key = new PipelineKey();
        key.words[PipelineKey.STAGES] = program;
        key.words[PipelineKey.FORMATS] = variant;
        return key;
    }

    private static List<Long> handles(List<Pipeline> pipelines) {
        return pipelines.stream().map(Pipeline::handle).toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private long held(long handle) {
        building.countDown();
        await(release);
        return handle;
    }

    @Test
    void theTableKeepsItsOwnCopyOfTheKey() {
        final PipelineKey scratch = key(PROGRAM, 1);
        table.get(scratch, false, () -> 7L);
        scratch.words[PipelineKey.FORMATS] = 2;
        assertNull(table.find(scratch));
        assertEquals(7L, table.find(key(PROGRAM, 1)).handle());
    }

    @Test
    void callersOfAKeyBeingBuiltWaitForThatBuild() throws InterruptedException {
        final AtomicInteger builds = new AtomicInteger();
        final Worker builder = TestThreads.start("builder", () -> table.get(key(PROGRAM, 1), false, () -> held(builds.incrementAndGet())));
        await(building);
        assertNull(table.find(key(PROGRAM, 1)));
        final Worker[] waiters = new Worker[4];
        for (int i = 0; i < waiters.length; i++) {
            waiters[i] = TestThreads.start("waiter " + i, () -> assertEquals(1L, table.get(key(PROGRAM, 1), false, builds::incrementAndGet).handle())).awaitBlocked();
        }
        release.countDown();
        builder.join();
        for (Worker waiter : waiters) {
            waiter.join();
        }
        assertEquals(1, builds.get());
    }

    @Test
    void differentKeysBuildAtTheSameTime() throws InterruptedException {
        final CountDownLatch both = new CountDownLatch(2);
        final LongSupplier meet = () -> {
            both.countDown();
            await(both);
            return 7L;
        };
        final Worker first = TestThreads.start("first", () -> table.get(key(PROGRAM, 1), false, meet));
        final Worker second = TestThreads.start("second", () -> table.get(key(PROGRAM, 2), false, meet));
        first.join();
        second.join();
    }

    @Test
    void aBuildMayTakeOtherEntriesOfTheTable() {
        final Pipeline whole = table.get(key(PROGRAM, 1), false, () -> table.get(key(PROGRAM, 2), false, () -> 7L).handle() + 1L);
        assertEquals(8L, whole.handle());
    }

    static Stream<Arguments> failures() {
        return Stream.of(
            arguments(new UnsupportedOperationException("no such feature"), false, true),
            arguments(new IllegalArgumentException(), true, false),
            arguments(new OutOfMemoryError(), true, false),
            arguments(new GpuDeviceLostError("vkCreateGraphicsPipelines", "lost"), true, true));
    }

    @ParameterizedTest(name = "{0}, built ahead {1}")
    @MethodSource("failures")
    void aCallerThatWaitsForABuildThatFailsBuildsForItselfOrGetsTheError(Throwable failure, boolean ahead, boolean handedOn) throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> assertSame(failure, assertThrows(Throwable.class, () -> table.get(key(PROGRAM, 1), ahead, () -> {
            held(0L);
            if (failure instanceof Error e) throw e;
            throw (RuntimeException) failure;
        }))));
        await(building);
        final Worker waiter = TestThreads.start("waiter", () -> {
            if (handedOn) assertSame(failure, assertThrows(Throwable.class, () -> table.get(key(PROGRAM, 1), false, NEVER)));
            else assertEquals(7L, table.get(key(PROGRAM, 1), false, () -> 7L).handle());
        }).awaitBlocked();
        release.countDown();
        builder.join();
        waiter.join();
        assertEquals(7L, table.get(key(PROGRAM, 1), false, () -> 7L).handle(), "tried again");
        assertEquals(List.of(7L), handles(table.evict(PROGRAM)));
    }

    @Test
    void evictionTakesOnlyWhatTheProgramOwns() {
        table.get(key(PROGRAM, 1), false, () -> 7L);
        table.get(key(PROGRAM, 2), false, () -> 8L);
        table.get(key(OTHER_PROGRAM, 1), false, () -> 9L);
        table.get(key(SHARED, 1), false, () -> 10L);
        assertEquals(List.of(7L, 8L), handles(table.evict(PROGRAM)));
        assertEquals(9L, table.find(key(OTHER_PROGRAM, 1)).handle());
        assertEquals(10L, table.find(key(SHARED, 1)).handle());
    }

    @Test
    void evictionWaitsForARunningBuildAndTakesItsResult() throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> assertThrows(IllegalStateException.class, () -> table.get(key(PROGRAM, 1), false, () -> held(7L))));
        await(building);
        final Worker waiter = TestThreads.start("waiter", () -> assertThrows(IllegalStateException.class, () -> table.get(key(PROGRAM, 1), false, NEVER))).awaitBlocked();
        final Worker evictor = TestThreads.start("evictor", () -> assertEquals(List.of(7L), handles(table.evict(PROGRAM)))).awaitBlocked();
        release.countDown();
        builder.join();
        waiter.join();
        evictor.join();
    }

    @Test
    void evictionDuringAFailingBuildEnds() throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> assertThrows(IllegalArgumentException.class, () -> table.get(key(PROGRAM, 1), false, () -> {
            held(0L);
            throw new IllegalArgumentException();
        })));
        await(building);
        final Worker evictor = TestThreads.start("evictor", () -> assertEquals(List.of(0L), handles(table.evict(PROGRAM)))).awaitBlocked();
        release.countDown();
        builder.join();
        evictor.join();
    }

    @Test
    void theOldHandleIsServedDuringARebuild() throws InterruptedException {
        final Pipeline pipeline = table.get(key(PROGRAM, 1), false, () -> 7L);
        final Worker rebuilder = TestThreads.start("rebuilder", () -> table.rebuild(pipeline, () -> held(8L)));
        await(building);
        assertEquals(7L, table.get(key(PROGRAM, 1), false, NEVER).handle());
        assertEquals(7L, table.find(key(PROGRAM, 1)).handle());
        release.countDown();
        rebuilder.join();
    }

    @Test
    void evictionDuringARebuildLeavesNoHandleBehind() throws InterruptedException {
        final Pipeline pipeline = table.get(key(PROGRAM, 1), false, () -> 7L);
        final Worker rebuilder = TestThreads.start("rebuilder", () -> assertEquals(7L, table.rebuild(pipeline, () -> held(8L))));
        await(building);
        final Worker evictor = TestThreads.start("evictor", () -> assertEquals(List.of(8L), handles(table.evict(PROGRAM)))).awaitBlocked();
        release.countDown();
        rebuilder.join();
        evictor.join();
    }

    @Test
    void closingBetweenTwoPartsOfABuildLeavesNothing() throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> assertThrows(IllegalStateException.class, () -> table.get(key(PROGRAM, 1), false, () -> {
            held(0L);
            return table.get(key(SHARED, 1), false, NEVER).handle();
        })));
        await(building);
        final Worker closer = TestThreads.start("closer", () -> assertEquals(List.of(0L), handles(table.close()))).awaitBlocked();
        release.countDown();
        builder.join();
        closer.join();
    }

    @Test
    void evictionDuringTheCloseWaitsForTheBuildAndTakesNothing() throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> assertThrows(IllegalStateException.class, () -> table.get(key(PROGRAM, 1), false, () -> held(7L))));
        await(building);
        final Worker closer = TestThreads.start("closer", () -> assertEquals(List.of(7L), handles(table.close()))).awaitBlocked();
        final Worker evictor = TestThreads.start("evictor", () -> assertEquals(List.of(), table.evict(PROGRAM))).awaitBlocked();
        release.countDown();
        builder.join();
        closer.join();
        evictor.join();
    }

    @Test
    void anInterruptedCallerStillGetsTheResult() throws InterruptedException {
        final Worker builder = TestThreads.start("builder", () -> table.get(key(PROGRAM, 1), false, () -> held(7L)));
        await(building);
        final AtomicInteger interrupted = new AtomicInteger();
        final Worker waiter = TestThreads.start("waiter", () -> {
            assertEquals(7L, table.get(key(PROGRAM, 1), false, NEVER).handle());
            if (Thread.interrupted()) interrupted.incrementAndGet();
        }).awaitBlocked();
        waiter.interrupt();
        release.countDown();
        builder.join();
        waiter.join();
        assertEquals(1, interrupted.get());
    }
}
