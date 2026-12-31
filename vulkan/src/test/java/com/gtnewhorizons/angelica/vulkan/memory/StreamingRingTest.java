package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamingRingTest {

    private static final int UNIFORM_ALIGNMENT = 256;
    private static final long CHUNK = StreamingRing.CHUNK_BYTES;
    private static final int CHUNKS_AT_CAP = (int) (StreamingRing.MAX_BYTES / CHUNK);

    private static final class Backing implements Memory {
        final List<Allocations.Buffer> live = new ArrayList<>();
        long next = 1;

        @Override
        public Allocations.Buffer allocate(long size, MemoryClass memClass) {
            final Allocations.Buffer b = new Allocations.Buffer(next, next, next << 32, size, memClass, 0);
            next++;
            live.add(b);
            return b;
        }

        @Override
        public void free(Allocations.Buffer buffer) {
            assertTrue(live.remove(buffer), "freed twice or never allocated");
        }

        @Override
        public long createTexelView(long buffer, int format, int usage, long offset, long range) {
            throw new AssertionError();
        }

        @Override
        public void destroyTexelView(long view) {
            throw new AssertionError();
        }
    }

    private static final class Host implements StreamingRing.Host, TimelineView {
        long completed;
        int flushRequests;
        final List<Long> waits = new ArrayList<>();

        @Override
        public void requestFlush() {
            flushRequests++;
        }

        @Override
        public TimelineView timeline() {
            return this;
        }

        @Override
        public long completed() {
            return completed;
        }

        @Override
        public void waitFor(long point) {
            waits.add(point);
            completed = Math.max(completed, point);
        }
    }

    private final Backing backing = new Backing();
    private final Host host = new Host();
    private final StreamingRing ring = new StreamingRing(backing, MemoryClass.STAGING, host, UNIFORM_ALIGNMENT);
    private long submitted;

    private StreamingRing.Slice alloc(long size) {
        return alloc(size, StreamingRing.DEFAULT_ALIGNMENT);
    }

    private StreamingRing.Slice alloc(long size, int alignment) {
        final StreamingRing.Slice slice = new StreamingRing.Slice();
        ring.alloc(size, alignment, slice);
        return slice;
    }

    private void submit() {
        ring.onSubmit(++submitted);
    }

    @Test
    void allocationsAreAlignedWithinAChunk() {
        final StreamingRing.Slice a = alloc(3);
        final StreamingRing.Slice b = alloc(5);
        final StreamingRing.Slice c = alloc(1, ring.uniformAlignment());
        assertSame(a.buffer(), b.buffer());
        assertEquals(0, a.offset());
        assertEquals(16, b.offset());
        assertEquals(256, c.offset());
        assertEquals(c.buffer().mapped() + 256, c.address());
    }

    @Test
    void aSerialNamesAChunkForAsLongAsItLives() {
        final StreamingRing.Slice slice = new StreamingRing.Slice();
        final List<Long> serials = new ArrayList<>();
        for (long size : new long[] {16, 16, CHUNK, CHUNK + 1}) {
            ring.alloc(size, StreamingRing.DEFAULT_ALIGNMENT, slice);
            serials.add(slice.serial());
        }
        submit();
        host.completed = submitted;
        for (long size : new long[] {CHUNK, CHUNK + 1}) {
            ring.alloc(size, StreamingRing.DEFAULT_ALIGNMENT, slice);
            serials.add(slice.serial());
        }
        assertEquals(List.of(-1L, -1L, -2L, -3L, -1L, -4L), serials);
    }

    @Test
    void alignmentsThatAreNotPowersOfTwoRoundUpToAMultiple() {
        alloc(16);
        assertEquals(24, alloc(12, 12).offset());
        assertEquals(36, alloc(12, 12).offset());
        assertThrows(IllegalArgumentException.class, () -> alloc(4, 0));
    }

    @Test
    void aChunkIsReusedOnceTheSubmitThatReadItCompletes() {
        final Allocations.Buffer first = alloc(CHUNK).buffer();
        submit();
        assertNotSame(first, alloc(CHUNK).buffer(), "its submit hasn't completed");
        host.completed = 1;
        final StreamingRing.Slice third = alloc(CHUNK);
        assertSame(first, third.buffer(), "before the ring grows");
        assertEquals(0, third.offset());
    }

    @Test
    void appendingToASubmittedChunkKeepsItBusyUntilTheLaterSubmit() {
        final Allocations.Buffer first = alloc(64).buffer();
        submit();
        assertSame(first, alloc(64).buffer());
        host.completed = 1;
        assertNotSame(first, alloc(CHUNK).buffer(), "the open recording reads it");
        submit();
        assertNotSame(first, alloc(CHUNK).buffer(), "the second submit reads it");
        host.completed = 2;
        submit();
        assertSame(first, alloc(CHUNK).buffer());
    }

    @Test
    void anOperationThatRunsPastTheCapKeepsAllItsSlicesUntilItsOwnSubmit() {
        final List<Allocations.Buffer> operation = new ArrayList<>();
        for (int i = 0; i <= CHUNKS_AT_CAP; i++) {
            operation.add(alloc(CHUNK).buffer());
        }
        assertEquals(1, host.flushRequests, "asked for, not carried out");
        assertEquals(List.of(), host.waits);
        assertEquals(CHUNKS_AT_CAP + 1, operation.stream().distinct().count(), "no chunk handed out twice");

        submit();
        assertEquals(List.of(), host.waits);
        assertTrue(backing.live.containsAll(operation), "the submit that reads them is not complete");
        host.completed = 1;
        submit();
        assertEquals(CHUNKS_AT_CAP, backing.live.size(), "what is above the cap is freed");
    }

    @Test
    void atTheCapASubmittedChunkIsWaitedForWithoutAskingForASubmit() {
        for (int i = 0; i < CHUNKS_AT_CAP; i++) {
            alloc(CHUNK);
            if (i < 2) submit();
        }
        alloc(64);
        assertEquals(0, host.flushRequests);
        assertEquals(List.of(1L), host.waits, "the oldest one");
        assertEquals(CHUNKS_AT_CAP, backing.live.size());
    }

    @Test
    void aOneOffIsFreedOnceItsSubmitCompletes() {
        final Allocations.Buffer big = alloc(CHUNK + 1).buffer();
        assertEquals(CHUNK + 1, big.size());
        submit();
        assertTrue(backing.live.contains(big));
        host.completed = 1;
        submit();
        assertFalse(backing.live.contains(big));
    }

    @Test
    void oneOffsAtTheCapWaitForTheOldestSubmittedOneThenAskForASubmit() {
        final long half = StreamingRing.MAX_BYTES / 2;
        final Allocations.Buffer first = alloc(half).buffer();
        submit();
        alloc(half);
        assertEquals(List.of(), host.waits);
        final Allocations.Buffer third = alloc(half).buffer();
        assertEquals(List.of(1L), host.waits);
        assertFalse(backing.live.contains(first));
        assertEquals(0, host.flushRequests);
        final Allocations.Buffer fourth = alloc(half).buffer();
        assertEquals(1, host.flushRequests, "both others are in the open recording");
        assertTrue(backing.live.containsAll(List.of(third, fourth)));
    }

    @Test
    void aChunkAtTheCapMakesRoomByWaitingForASubmittedOneOff() {
        final Allocations.Buffer big = alloc(StreamingRing.MAX_BYTES).buffer();
        submit();
        alloc(64);
        assertEquals(List.of(1L), host.waits);
        assertFalse(backing.live.contains(big));
        assertEquals(0, host.flushRequests);
    }

    @Test
    void requestsAboveTwoGibKeepTheirSize() {
        final long size = 3L << 30;
        assertEquals(size, alloc(size).buffer().size());
    }

    @Test
    void destroyFreesEverything() {
        alloc(64);
        alloc(CHUNK * 2);
        ring.destroy();
        assertEquals(List.of(), backing.live);
    }
}
