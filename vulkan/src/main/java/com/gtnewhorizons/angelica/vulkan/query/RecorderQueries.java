package com.gtnewhorizons.angelica.vulkan.query;

import com.gtnewhorizons.angelica.vulkan.debug.RepeatLimit;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.pipeline.ScopeListener;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Kind;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Status;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

public final class RecorderQueries implements RecorderLayer, ScopeListener {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final RepeatLimit REPEATS = new RepeatLimit();
    private static final String LOST = "The graphics driver lost a query result, so a count or time reads as missing.";

    // Query results can arrive a little after the driver reports the submit as finished
    static final long AVAILABILITY_WAIT_NANOS = 2_000_000_000L;
    // Both Metal drivers return wrong counts once a render pass has thousands of queries
    static final int PASS_QUERIES = 2048;
    private static final int PROFILER_POOLS = 16;

    private final QueryBackend backend;
    private final TimestampConvert timestamps;
    private final Set<Kind> supported;
    private final LongSupplier clock;
    private Chunk[] chunks = new Chunk[4];
    private int chunkCount;
    private final Chunk[] current = new Chunk[QueryBackend.TYPES];
    @SuppressWarnings("unchecked")
    private final ArrayDeque<Chunk>[] retiring = new ArrayDeque[QueryBackend.TYPES];
    @SuppressWarnings("unchecked")
    private final ArrayDeque<Chunk>[] free = new ArrayDeque[QueryBackend.TYPES];
    private @Nullable QueryObject scoped;
    private int openSlot = -1;
    private @Nullable QueryObject elapsed;
    private boolean suspended;
    private int passQueries;
    private @Nullable QueryObject passTime;
    private int passTimeSlot;
    private @Nullable QueryObject lastTime;
    private long lastTimeEpoch;
    private int lastTimeWork;
    private int lastTimePasses;
    private int passes;
    private final ArrayDeque<QueryObject> unusedTimes = new ArrayDeque<>();
    private final long[] single = new long[2];
    private final long[] range = new long[2 * Chunk.SIZE];

    RecorderQueries(QueryBackend backend, TimestampConvert timestamps, Set<Kind> supported, LongSupplier clock) {
        this.backend = backend;
        this.timestamps = timestamps;
        this.supported = supported;
        this.clock = clock;
        for (int i = 0; i < QueryBackend.TYPES; i++) {
            retiring[i] = new ArrayDeque<>();
            free[i] = new ArrayDeque<>();
        }
    }

    public static RecorderQueries attach(Recorder recorder, Recorders recorders, VulkanDevice device) {
        final VkCaps caps = device.caps();
        final TimestampConvert timestamps = TimestampConvert.of(caps.timestampValidBits(), caps.limits().timestampPeriod());
        final RecorderQueries queries = new RecorderQueries(new VulkanQueryBackend(recorder, recorders, device), timestamps, supportedKinds(caps::has, timestamps), System::nanoTime);
        recorder.addLayer(queries);
        return queries;
    }

    static Set<Kind> supportedKinds(Predicate<DeviceFeature> has, TimestampConvert timestamps) {
        final EnumSet<Kind> kinds = EnumSet.of(Kind.ANY_SAMPLES_PASSED);
        if (has.test(DeviceFeature.OCCLUSION_QUERY_PRECISE)) kinds.add(Kind.SAMPLES_PASSED);
        if (timestamps.supported()) {
            kinds.add(Kind.TIMESTAMP);
            kinds.add(Kind.TIME_ELAPSED);
        }
        return kinds;
    }

    boolean supports(Kind kind) {
        return supported.contains(kind);
    }

    void begin(QueryObject q, Kind kind) {
        final boolean isElapsed = kind == Kind.TIME_ELAPSED;
        if (q.active || (isElapsed ? elapsed : scoped) != null) throw new IllegalStateException(kind + " is counted already");
        backend.serveRequests();
        restart(q, kind);
        if (isElapsed) {
            timestamp(q);
            elapsed = q;
        } else {
            scoped = q;
            if (backend.scopeOpen()) openSegment();
        }
        q.active = true;
    }

    void end(Kind kind) {
        final QueryObject q = kind == Kind.TIME_ELAPSED ? elapsed : scoped;
        if (q == null || q.kind != kind) throw new IllegalStateException(kind + " is not counted");
        backend.serveRequests();
        finish(q);
    }

    void counter(QueryObject q) {
        backend.serveRequests();
        restart(q, Kind.TIMESTAMP);
        timestamp(q);
        q.ended = true;
    }

    void delete(QueryObject q) {
        if (q.active) finish(q);
        drop(q);
    }

    void lose(QueryObject q) {
        if (q.head < 0) return;
        q.lost = true;
        drop(q);
    }

    public boolean timesOnlyPasses() {
        return backend.timesOnlyPasses();
    }

    QueryObject sharedTime() {
        backend.serveRequests();
        QueryObject time = passTime;
        if (time == null) time = isLastTimeCurrent() ? lastTime : newTime();
        time.users++;
        return time;
    }

    private boolean isLastTimeCurrent() {
        return lastTime != null && !backend.scopeOpen() && lastTimePasses == passes && lastTimeWork == backend.workRecorded() && lastTimeEpoch == backend.recordingEpoch();
    }

    private QueryObject newTime() {
        QueryObject time = unusedTimes.poll();
        if (time == null) time = new QueryObject();
        restart(time, Kind.TIMESTAMP);
        time.ended = true;
        time.users = 1;
        time.lost = !hasSlotForProfiler();
        final int slot = time.lost ? -1 : allocate(QueryBackend.TIMESTAMP, time);
        if (backend.scopeOpen()) {
            passTime = time;
            passTimeSlot = slot;
        } else {
            writeTime(time, slot);
        }
        return time;
    }

    private boolean hasSlotForProfiler() {
        final Chunk c = current[QueryBackend.TIMESTAMP];
        return c != null && c.used < Chunk.SIZE || retiring[QueryBackend.TIMESTAMP].size() + 1 < PROFILER_POOLS;
    }

    private void writeTime(QueryObject time, int slot) {
        if (slot >= 0) backend.writeTimeBetweenPasses(chunk(slot).pool, index(slot));
        if (lastTime != null) release(lastTime);
        lastTime = time;
        lastTimePasses = passes;
        lastTimeWork = backend.workRecorded();
        lastTimeEpoch = backend.recordingEpoch();
    }

    void release(QueryObject time) {
        if (--time.users != 0) return;
        drop(time);
        unusedTimes.push(time);
    }

    private void forgetTimes() {
        if (passTime != null) release(passTime);
        if (lastTime != null) release(lastTime);
        passTime = null;
        lastTime = null;
    }

    Status result(QueryObject q, boolean wait) {
        if (!q.ended || q.lost) return Status.NO_RESULT;
        backend.serveRequests();
        collect(q);
        if (q.head >= 0) {
            final boolean unsubmitted = point(q.tail) == 0L;
            if (!wait) {
                if (unsubmitted && q.polled) backend.requestFlush();
                q.polled = true;
                return Status.PENDING;
            }
            if (unsubmitted) backend.flush();
            while (q.head >= 0) {
                backend.waitFor(point(q.head));
                collect(q);
                if (q.head >= 0) Thread.yield();
            }
        }
        return q.lost ? Status.NO_RESULT : Status.OK;
    }

    public boolean needsNewPass() {
        return passQueries >= PASS_QUERIES;
    }

    public void suspend() {
        closeSegment();
        suspended = true;
    }

    public void resume() {
        if (!suspended) throw new IllegalStateException("queries resumed without a suspend");
        suspended = false;
        if (backend.scopeOpen()) openSegment();
    }

    private void restart(QueryObject q, Kind kind) {
        drop(q);
        q.kind = kind;
        q.ended = false;
        q.lost = false;
        q.polled = false;
        q.missingSince = 0L;
        q.value = 0L;
        q.folded = 0;
    }

    private void finish(QueryObject q) {
        if (q.kind == Kind.TIME_ELAPSED) {
            timestamp(q);
            elapsed = null;
        } else {
            closeSegment();
            scoped = null;
        }
        q.active = false;
        q.ended = true;
    }

    private void timestamp(QueryObject q) {
        final int slot = allocate(QueryBackend.TIMESTAMP, q);
        if (slot >= 0) backend.writeTimestamp(chunk(slot).pool, index(slot));
    }

    private void openSegment() {
        final QueryObject q = scoped;
        if (q == null || q.lost || suspended) return;
        final int slot = allocate(QueryBackend.OCCLUSION, q);
        if (slot < 0) return;
        passQueries++;
        backend.begin(chunk(slot).pool, index(slot), q.kind == Kind.SAMPLES_PASSED);
        openSlot = slot;
    }

    private void closeSegment() {
        if (openSlot < 0) return;
        backend.end(chunk(openSlot).pool, index(openSlot));
        openSlot = -1;
    }

    @Override
    public void scopeBegun() {
        passQueries = 0;
        passes++;
        openSegment();
    }

    @Override
    public void scopeEnding() {
        closeSegment();
    }

    @Override
    public void clearPassRecorded() {
        passes++;
    }

    @Override
    public void scopeEnded() {
        final QueryObject time = passTime;
        if (time == null) return;
        passTime = null;
        writeTime(time, passTimeSlot);
    }

    private Chunk chunk(int slot) {
        return chunks[slot / Chunk.SIZE];
    }

    private static int index(int slot) {
        return slot % Chunk.SIZE;
    }

    private int allocate(int type, QueryObject q) {
        Chunk c = current[type];
        if (c == null || c.used == Chunk.SIZE) {
            if (c != null) {
                retiring[type].add(c);
                current[type] = null;
            }
            c = acquire(type);
            if (c == null) {
                q.lost = true;
                return -1;
            }
            current[type] = c;
        }
        final int i = c.used++;
        final int slot = c.id * Chunk.SIZE + i;
        c.owner[i] = q;
        c.epoch[i] = backend.recordingEpoch();
        c.point[i] = 0L;
        c.next[i] = -1;
        if (q.head < 0) q.head = slot;
        else chunk(q.tail).next[index(q.tail)] = slot;
        q.tail = slot;
        return slot;
    }

    private @Nullable Chunk acquire(int type) {
        harvest();
        if (free[type].isEmpty() && !create(type)) return null;
        final Chunk c = free[type].peek();
        backend.reset(c.pool);
        free[type].poll();
        c.used = 0;
        c.submitted = 0;
        return c;
    }

    private boolean create(int type) {
        final long pool;
        try {
            pool = backend.createPool(type);
        } catch (VulkanException e) {
            if (Vk.isOutOfMemory(e.result())) return false;
            throw e;
        }
        int id = 0;
        while (id < chunkCount && chunks[id] != null) {
            id++;
        }
        if (id == chunks.length) chunks = Arrays.copyOf(chunks, id * 2);
        if (id == chunkCount) chunkCount++;
        chunks[id] = new Chunk(id, type, pool);
        free[type].add(chunks[id]);
        return true;
    }

    private long point(int slot) {
        final Chunk c = chunk(slot);
        final int i = index(slot);
        long p = c.point[i];
        if (p == 0L) {
            p = backend.submittedPoint(c.epoch[i]);
            c.point[i] = p;
        }
        return p;
    }

    private void collect(QueryObject q) {
        while (q.head >= 0) {
            final int slot = q.head;
            final long p = point(slot);
            if (p == 0L || !backend.isComplete(p)) return;
            backend.read(chunk(slot).pool, index(slot), 1, single);
            if (single[1] == 0L) {
                missing(q);
                return;
            }
            fold(q, slot, single[0]);
        }
    }

    private void missing(QueryObject q) {
        final long now = clock.getAsLong();
        if (q.missingSince == 0L) q.missingSince = now;
        if (now - q.missingSince < AVAILABILITY_WAIT_NANOS) return;
        q.lost = true;
        drop(q);
        final int seen = REPEATS.count(true, 0, LOST);
        if (seen != 0) LOG.error("{}{}", LOST, RepeatLimit.suffix(seen));
    }

    private void fold(QueryObject q, int slot, long raw) {
        switch (q.kind) {
            case SAMPLES_PASSED -> q.value += raw;
            case ANY_SAMPLES_PASSED -> q.value = (q.value | raw) != 0L ? 1L : 0L;
            case TIMESTAMP -> q.value = timestamps.nanos(raw);
            case TIME_ELAPSED -> q.value = q.folded == 0 ? raw : timestamps.nanos(raw - q.value);
        }
        q.folded++;
        q.missingSince = 0L;
        final Chunk c = chunk(slot);
        c.owner[index(slot)] = null;
        q.head = c.next[index(slot)];
        if (q.head < 0) q.tail = -1;
    }

    private void drop(QueryObject q) {
        for (int slot = q.head; slot >= 0; slot = chunk(slot).next[index(slot)]) {
            chunk(slot).owner[index(slot)] = null;
        }
        q.head = -1;
        q.tail = -1;
    }

    // A driver callback that comes late can mark a reused query as finished
    private void harvest() {
        for (int type = 0; type < QueryBackend.TYPES; type++) {
            boolean complete = true;
            for (int n = retiring[type].size(); n > 0; n--) {
                final Chunk c = retiring[type].poll();
                complete = complete && isComplete(c);
                (complete && isRead(c) ? free[type] : retiring[type]).add(c);
            }
        }
    }

    private boolean isComplete(Chunk c) {
        final long last = point(c.id * Chunk.SIZE + Chunk.SIZE - 1);
        return last != 0L && backend.isComplete(last);
    }

    private boolean isRead(Chunk c) {
        backend.read(c.pool, 0, Chunk.SIZE, range);
        return allAvailable() && foldAll(c);
    }

    private boolean foldAll(Chunk c) {
        for (int i = 0; i < Chunk.SIZE; i++) {
            final QueryObject q = c.owner[i];
            if (q == null) continue;
            final int slot = c.id * Chunk.SIZE + i;
            if (q.head != slot) collect(q);
            if (c.owner[i] == null) continue;
            if (q.head != slot) return false;
            fold(q, slot, range[2 * i]);
        }
        return true;
    }

    private boolean allAvailable() {
        for (int i = 1; i < range.length; i += 2) {
            if (range[i] == 0L) return false;
        }
        return true;
    }

    void destroyFreePools() {
        harvest();
        for (ArrayDeque<Chunk> chunksOfType : free) {
            Chunk c;
            while ((c = chunksOfType.poll()) != null) {
                chunks[c.id] = null;
                backend.destroyPool(c.type, c.pool);
            }
        }
    }

    @Override
    public void rolled(RecordingEpochs epochs) {
        for (int type = 0; type < QueryBackend.TYPES; type++) {
            if (current[type] != null) notePoints(current[type]);
            for (Chunk c : retiring[type]) {
                notePoints(c);
            }
        }
        harvest();
    }

    private void notePoints(Chunk c) {
        while (c.submitted < c.used && point(c.id * Chunk.SIZE + c.submitted) != 0L) {
            c.submitted++;
        }
    }

    @Override
    public void abandoned(RecordingEpochs epochs) {
        final long epoch = epochs.openEpoch();
        if (epoch == 0L) return;
        forgetTimes();
        openSlot = -1;
        for (int n = 0; n < chunkCount; n++) {
            final Chunk c = chunks[n];
            if (c == null) continue;
            boolean hit = false;
            for (int i = 0; i < c.used; i++) {
                if (c.epoch[i] != epoch) continue;
                hit = true;
                final QueryObject q = c.owner[i];
                if (q != null) {
                    q.lost = true;
                    drop(q);
                }
            }
            if (!hit) continue;
            if (current[c.type] == c) current[c.type] = null;
            retiring[c.type].remove(c);
        }
    }

    @Override
    public void destroy() {
        for (int i = 0; i < chunkCount; i++) {
            if (chunks[i] != null) backend.destroyPool(chunks[i].type, chunks[i].pool);
        }
        backend.destroy();
    }
}
