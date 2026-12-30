package com.gtnewhorizons.angelica.vulkan.query;

import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Kind;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.vulkan.VK10;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class QuerySegmentTest {

    private static final class FakeBackend implements QueryBackend {
        final Map<Long, Long> results = new HashMap<>();
        final Map<Long, Integer> earlyReads = new HashMap<>();
        final List<Long> resets = new ArrayList<>();
        long lagNanos;
        long created;
        long pools = Long.MAX_VALUE;
        long epoch = 1L;
        long submitted;
        long completed;
        long now = 1L;
        boolean scopeOpen;
        int open;
        int written;
        int work;

        private static long slot(long pool, int index) {
            return pool << 32 | index;
        }

        @Override
        public long createPool(int type) {
            if (created == pools) throw new VulkanException("vkCreateQueryPool", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
            return ++created;
        }
        @Override
        public void destroyPool(int type, long pool) {}
        @Override
        public void reset(long pool) {
            resets.add(pool);
            for (int i = 0; i < Chunk.SIZE; i++) {
                results.remove(slot(pool, i));
            }
        }

        @Override
        public boolean scopeOpen() {
            return scopeOpen;
        }

        @Override
        public long recordingEpoch() {
            return epoch;
        }

        @Override
        public void begin(long pool, int index, boolean precise) {
            open++;
        }

        @Override
        public void end(long pool, int index) {
            open--;
        }

        @Override
        public void writeTimestamp(long pool, int index) {
            written++;
        }

        @Override
        public boolean timesOnlyPasses() {
            return true;
        }

        @Override
        public void writeTimeBetweenPasses(long pool, int index) {
            assertFalse(scopeOpen, "a time inside a render pass");
            written++;
        }

        @Override
        public int workRecorded() {
            return work;
        }

        @Override
        public void read(long pool, int first, int count, long[] out) {
            for (int i = 0; i < count; i++) {
                final Integer early = earlyReads.computeIfPresent(slot(pool, first + i), (_, left) -> left - 1);
                final boolean late = early != null && early >= 0;
                if (late) now += lagNanos;
                final Long value = late ? null : results.get(slot(pool, first + i));
                out[2 * i] = value == null ? -1L : value;
                out[2 * i + 1] = value == null ? 0L : 1L;
            }
            now += 1_000_000L;
        }

        @Override
        public long submittedPoint(long e) {
            return e > submitted ? 0L : e;
        }

        @Override
        public boolean isComplete(long point) {
            return point <= completed;
        }

        @Override
        public void waitFor(long point) {
            completed = Math.max(completed, point);
        }

        @Override
        public void flush() {
            submitted = epoch++;
        }

        @Override
        public void requestFlush() {}
        @Override
        public void serveRequests() {}
        @Override
        public void destroy() {}

        void result(long pool, int index, long value) {
            results.put(slot(pool, index), value);
        }
    }

    private final FakeBackend backend = new FakeBackend();
    private final RecorderQueries queries = new RecorderQueries(backend, TimestampConvert.of(64, 1.0f), EnumSet.allOf(Kind.class), () -> backend.now);

    private void complete() {
        backend.flush();
        backend.completed = backend.submitted;
    }

    private void openPass() {
        backend.scopeOpen = true;
        queries.scopeBegun();
    }

    private void closePass() {
        queries.scopeEnding();
        backend.scopeOpen = false;
        queries.scopeEnded();
    }

    private void pass() {
        openPass();
        closePass();
    }

    private void drop() {
        final RecordingEpochs epochs = new RecordingEpochs();
        for (epochs.begin(); epochs.openEpoch() < backend.epoch; epochs.begin()) {
            epochs.submitted(epochs.openEpoch());
        }
        queries.abandoned(epochs);
        backend.epoch++;
    }

    private QueryObject begun(Kind kind) {
        final QueryObject q = new QueryObject();
        queries.begin(q, kind);
        return q;
    }

    private QueryObject counter() {
        final QueryObject q = new QueryObject();
        queries.counter(q);
        return q;
    }

    private List<QueryObject> poolOfCounters(long pool, long first) {
        final List<QueryObject> filled = new ArrayList<>();
        for (int i = 0; i < Chunk.SIZE; i++) {
            filled.add(counter());
            backend.result(pool, i, first + i);
        }
        return filled;
    }

    private long resultOf(QueryObject q) {
        assertEquals(Status.OK, queries.result(q, true));
        return q.value;
    }

    private void assertTakesPool(long pool, Runnable next) {
        backend.resets.clear();
        next.run();
        assertEquals(List.of(pool), backend.resets);
    }

    @Test
    void aLoopOfPollsEndsOnAResultThatNeverBecomesAvailable() {
        final QueryObject q = counter();
        complete();
        backend.now += RecorderQueries.AVAILABILITY_WAIT_NANOS;
        assertEquals(Status.PENDING, queries.result(q, false), "the time counts from the first look");
        backend.now += RecorderQueries.AVAILABILITY_WAIT_NANOS - 2_000_000L;
        assertEquals(Status.PENDING, queries.result(q, false));
        backend.now += 1_000_000L;
        assertEquals(Status.NO_RESULT, queries.result(q, false));
        backend.result(1, 0, 5L);
        assertEquals(Status.NO_RESULT, queries.result(q, true));
    }

    @Test
    void theTimeLimitStartsAgainAfterProgress() {
        backend.lagNanos = 900_000_000L;
        final QueryObject q = begun(Kind.SAMPLES_PASSED);
        pass();
        backend.flush();
        pass();
        queries.end(Kind.SAMPLES_PASSED);
        for (int i = 0; i < 2; i++) {
            backend.result(1, i, 1L);
            backend.earlyReads.put(FakeBackend.slot(1, i), 2);
        }
        assertEquals(2L, resultOf(q));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFullPoolThatTheGpuStillNeedsIsNotReset(boolean submitted) {
        poolOfCounters(1, 1L);
        if (submitted) backend.flush();
        assertTakesPool(2, this::counter);
    }

    @Test
    void aCompletedPoolIsReadIntoItsQueriesBeforeItIsReused() {
        final List<QueryObject> filled = poolOfCounters(1, 1000L);
        complete();
        assertTakesPool(1, this::counter);
        assertEquals(7L, filled.get(7).value - filled.get(0).value);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMissingResultKeepsOnlyItsOwnPoolFromBeingUsedAgain(boolean deleted) {
        final QueryObject missing = poolOfCounters(1, 1L).get(0);
        backend.results.remove(FakeBackend.slot(1, 0));
        if (deleted) queries.delete(missing);
        poolOfCounters(2, 1000L);
        complete();
        assertTakesPool(2, this::counter);
    }

    @Test
    void aQueryWithAMissingResultInAnEarlierPoolKeepsOnlyItsOwnPools() {
        begun(Kind.ANY_SAMPLES_PASSED);
        for (int i = 0; i < 3 * Chunk.SIZE; i++) {
            if (i == Chunk.SIZE + 1) {
                queries.end(Kind.ANY_SAMPLES_PASSED);
                begun(Kind.ANY_SAMPLES_PASSED);
            }
            pass();
            if (i != Chunk.SIZE - 1) backend.result(1 + i / Chunk.SIZE, i % Chunk.SIZE, 1L);
        }
        queries.end(Kind.ANY_SAMPLES_PASSED);
        complete();
        begun(Kind.ANY_SAMPLES_PASSED);
        assertTakesPool(3, this::pass);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"SAMPLES_PASSED", "TIME_ELAPSED"})
    void aQueryThatFindsNoPoolIsLostAndTheRecordingGoesOn(Kind kind) {
        backend.pools = 0L;
        openPass();
        final QueryObject q = begun(kind);
        backend.pools = 1L;
        closePass();
        openPass();
        backend.pools = 0L;
        queries.end(kind);
        assertEquals(0L, backend.created + backend.open + backend.written);
        assertEquals(Status.NO_RESULT, queries.result(q, true));
        backend.pools = 1L;
        queries.begin(q, kind);
        assertFalse(q.lost);
    }

    @Test
    void aResultThatIsReadStaysWhenTheOthersAreLost() {
        final QueryObject read = counter();
        final QueryObject unread = counter();
        backend.result(1, 0, 5L);
        backend.result(1, 1, 6L);
        assertEquals(5L, resultOf(read));
        for (QueryObject q : List.of(read, unread)) {
            queries.lose(q);
        }
        assertEquals(5L, resultOf(read));
        assertEquals(Status.NO_RESULT, queries.result(unread, true));
    }

    @Test
    void whatADroppedRecordingAskedForHasNoResultAndItsPoolIsNotUsedAgain() {
        final QueryObject counter = counter();
        openPass();
        begun(Kind.SAMPLES_PASSED);
        drop();
        backend.open = 0;
        queries.end(Kind.SAMPLES_PASSED);
        assertEquals(0, backend.open, "an end without a begin");
        assertEquals(Status.NO_RESULT, queries.result(counter, true));
        assertTakesPool(3, this::counter);
    }

    @Test
    void aQueryThatSurvivesADroppedRecordingFoldsItsSlotsInOrder() {
        final QueryObject elapsed = begun(Kind.TIME_ELAPSED);
        complete();
        counter();
        drop();
        queries.end(Kind.TIME_ELAPSED);
        for (int i = 0; i < Chunk.SIZE; i++) {
            counter();
        }
        complete();
        backend.result(1, 0, 1000L);
        for (int i = 0; i < Chunk.SIZE; i++) {
            backend.result(2, i, 1750L);
        }
        queries.rolled(null);
        assertEquals(750L, resultOf(elapsed));
    }

    @Test
    void aQueryLostWithARecordingDoesNotHoldBackLaterPools() {
        final QueryObject elapsed = begun(Kind.TIME_ELAPSED);
        drop();
        queries.end(Kind.TIME_ELAPSED);
        for (int i = 0; i < Chunk.SIZE; i++) {
            counter();
        }
        complete();
        for (int i = 0; i < Chunk.SIZE; i++) {
            backend.result(2, i, 1L);
        }
        queries.rolled(null);
        for (int i = 0; i < Chunk.SIZE; i++) {
            counter();
        }
        assertEquals(3L, backend.created);
        assertEquals(Status.NO_RESULT, queries.result(elapsed, true));
    }

    @Test
    void aTimeThatWaitsForAPassIsLostWithItsRecording() {
        openPass();
        final QueryObject time = queries.sharedTime();
        drop();
        backend.scopeOpen = false;
        assertEquals(Status.NO_RESULT, queries.result(time, true));
        pass();
        assertEquals(0, backend.written);
        assertNotSame(time, queries.sharedTime());
    }

    @Test
    void aRenderPassTakesALimitedNumberOfOcclusionQueries() {
        openPass();
        for (int i = 0; i < RecorderQueries.PASS_QUERIES; i++) {
            assertFalse(queries.needsNewPass());
            begun(Kind.ANY_SAMPLES_PASSED);
            queries.end(Kind.ANY_SAMPLES_PASSED);
        }
        assertTrue(queries.needsNewPass());
        queries.suspend();
        queries.resume();
        assertTrue(queries.needsNewPass(), "after a pass of the backend in the same render pass");
        closePass();
        openPass();
        assertFalse(queries.needsNewPass());
    }

    @Test
    void aTimeIsNotSharedOverASubmit() {
        final QueryObject time = queries.sharedTime();
        assertSame(time, queries.sharedTime());
        backend.flush();
        assertNotSame(time, queries.sharedTime());
    }

    @Test
    void theProfilersTimesLeavePoolsToTheGame() {
        QueryObject time = null;
        for (int i = 0; i < 32 * Chunk.SIZE; i++) {
            backend.work++;
            time = queries.sharedTime();
        }
        assertTrue(time.lost);
        assertEquals(16L, backend.created);
        assertFalse(counter().lost);
        backend.work++;
        assertFalse(queries.sharedTime().lost, "the pool of the game's query has room");
    }

    @ParameterizedTest
    @CsvSource({
        "OCCLUSION_QUERY_PRECISE, 0, SAMPLES_PASSED, ",
        ", 36, TIMESTAMP, TIME_ELAPSED"})
    void aDeviceCountsWhatItsFeaturesAllow(DeviceFeature feature, int timestampBits, Kind first, Kind second) {
        final EnumSet<Kind> expected = EnumSet.of(Kind.ANY_SAMPLES_PASSED, first);
        if (second != null) expected.add(second);
        assertEquals(expected, RecorderQueries.supportedKinds(f -> f == feature, TimestampConvert.of(timestampBits, 1.0f)));
    }
}
