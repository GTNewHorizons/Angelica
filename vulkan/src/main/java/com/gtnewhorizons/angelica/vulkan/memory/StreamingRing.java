package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.ArrayList;

@Accessors(fluent = true)
public final class StreamingRing implements Destroyable {

    public static final long CHUNK_BYTES = 4L << 20;
    public static final long MAX_BYTES = 64L << 20;
    public static final int DEFAULT_ALIGNMENT = 16;

    public interface Host {
        TimelineView timeline();

        void requestFlush();

        void waitFor(long point);
    }

    @Accessors(fluent = true)
    @Getter
    public static final class Slice {
        private Allocations.Buffer buffer;
        private long serial;
        private long offset;
        private long address;
    }

    private static final class Chunk {
        final Allocations.Buffer buffer;
        final long serial;
        long head;
        boolean inRecording;
        long lastUse;

        Chunk(Allocations.Buffer buffer, long serial) {
            this.buffer = buffer;
            this.serial = serial;
        }
    }

    private final Memory memory;
    private final MemoryClass memClass;
    private final Host host;
    @Getter private final int uniformAlignment;
    private final ArrayList<Chunk> chunks = new ArrayList<>();
    private final ArrayList<Chunk> oneOffs = new ArrayList<>();
    private Chunk current;
    private long allocated;
    private long nextSerial = -1L;

    public StreamingRing(Memory memory, MemoryClass memClass, Host host, int minUniformBufferOffsetAlignment) {
        this.memory = memory;
        this.memClass = memClass;
        this.host = host;
        this.uniformAlignment = Math.max(DEFAULT_ALIGNMENT, minUniformBufferOffsetAlignment);
    }

    public void alloc(long size, int alignment, Slice out) {
        if (size <= 0L) throw new IllegalArgumentException("size " + size);
        if (alignment <= 0) throw new IllegalArgumentException("alignment " + alignment);
        if (size > CHUNK_BYTES) {
            take(oneOff(size), 0L, size, out);
            return;
        }
        if (current != null) {
            final long offset = align(current.head, alignment);
            if (offset + size <= CHUNK_BYTES) {
                take(current, offset, size, out);
                return;
            }
        }
        current = nextChunk();
        take(current, 0L, size, out);
    }

    private static void take(Chunk chunk, long offset, long size, Slice out) {
        chunk.head = offset + size;
        chunk.inRecording = true;
        out.buffer = chunk.buffer;
        out.serial = chunk.serial;
        out.offset = offset;
        out.address = chunk.buffer.mapped() + offset;
    }

    private Chunk nextChunk() {
        freeFinished();
        for (int i = 0; i < chunks.size(); i++) {
            final Chunk c = chunks.get(i);
            if (isFinished(c)) return reset(c);
        }
        while (allocated + CHUNK_BYTES > MAX_BYTES) {
            final Chunk chunk = oldestSubmitted(chunks);
            if (chunk != null) {
                host.waitFor(chunk.lastUse);
                return reset(chunk);
            }
            if (!freeOldestOneOff()) {
                host.requestFlush();
                break;
            }
        }
        return add(chunks, CHUNK_BYTES);
    }

    private Chunk oneOff(long size) {
        freeFinished();
        while (allocated + size > MAX_BYTES) {
            if (!freeOldestOneOff()) {
                host.requestFlush();
                break;
            }
        }
        return add(oneOffs, size);
    }

    private boolean freeOldestOneOff() {
        final Chunk oldest = oldestSubmitted(oneOffs);
        if (oldest == null) return false;
        host.waitFor(oldest.lastUse);
        free(oneOffs, oneOffs.indexOf(oldest));
        return true;
    }

    private static Chunk oldestSubmitted(ArrayList<Chunk> list) {
        Chunk oldest = null;
        for (int i = 0; i < list.size(); i++) {
            final Chunk c = list.get(i);
            if (!c.inRecording && (oldest == null || c.lastUse < oldest.lastUse)) oldest = c;
        }
        return oldest;
    }

    private boolean isFinished(Chunk c) {
        return !c.inRecording && host.timeline().isComplete(c.lastUse);
    }

    private static Chunk reset(Chunk c) {
        c.head = 0L;
        return c;
    }

    private Chunk add(ArrayList<Chunk> list, long size) {
        final Chunk c = new Chunk(memory.allocate(size, memClass), nextSerial--);
        list.add(c);
        allocated += size;
        return c;
    }

    private void free(ArrayList<Chunk> list, int i) {
        final Allocations.Buffer buffer = list.remove(i).buffer;
        allocated -= buffer.size();
        memory.free(buffer);
    }

    private void freeFinished() {
        for (int i = oneOffs.size() - 1; i >= 0; i--) {
            if (isFinished(oneOffs.get(i))) free(oneOffs, i);
        }
        for (int i = chunks.size() - 1; i >= 0 && allocated > MAX_BYTES; i--) {
            final Chunk c = chunks.get(i);
            if (c != current && isFinished(c)) free(chunks, i);
        }
    }

    public void onSubmit(long point) {
        stamp(chunks, point);
        stamp(oneOffs, point);
        freeFinished();
    }

    private static void stamp(ArrayList<Chunk> list, long point) {
        for (int i = 0; i < list.size(); i++) {
            final Chunk c = list.get(i);
            if (c.inRecording) {
                c.lastUse = point;
                c.inRecording = false;
            }
        }
    }

    private static long align(long offset, int alignment) {
        if ((alignment & alignment - 1) == 0) return offset + alignment - 1 & -(long) alignment;
        return (offset + alignment - 1) / alignment * alignment;
    }

    @Override
    public void destroy() {
        while (!chunks.isEmpty()) {
            free(chunks, chunks.size() - 1);
        }
        while (!oneOffs.isEmpty()) {
            free(oneOffs, oneOffs.size() - 1);
        }
        current = null;
    }
}
