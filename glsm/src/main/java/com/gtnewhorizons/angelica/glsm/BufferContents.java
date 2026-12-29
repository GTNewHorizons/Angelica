package com.gtnewhorizons.angelica.glsm;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

public final class BufferContents {

    private BufferContents() {}

    static final int MAX_BUFFER_BYTES = 4 << 20;
    static final int MAX_BYTES = 64 << 20;

    private record Contents(ByteBuffer bytes, boolean writable) {
        boolean contains(long offset, long size) {
            return offset >= 0L && size > 0L && offset + size <= bytes.capacity();
        }
    }

    private static final Int2ObjectLinkedOpenHashMap<Contents> contents = new Int2ObjectLinkedOpenHashMap<>();
    private static final IntOpenHashSet gpuWritable = new IntOpenHashSet();
    private static int totalBytes;

    static synchronized void store(int buffer, long src, long size, boolean writable) {
        forget(buffer);
        if (src == 0L || size <= 0L || size > MAX_BUFFER_BYTES || gpuWritable.contains(buffer)) return;
        while (totalBytes + size > MAX_BYTES) free(contents.removeFirst());
        final ByteBuffer bytes = memAlloc((int) size);
        memCopy(src, memAddress0(bytes), size);
        contents.put(buffer, new Contents(bytes, writable));
        totalBytes += (int) size;
    }

    static synchronized void write(int buffer, long offset, long src, long size) {
        final Contents copy = contents.get(buffer);
        if (copy != null && copy.writable && copy.contains(offset, size)) memCopy(src, memAddress0(copy.bytes) + offset, size);
    }

    static synchronized void forget(int buffer) {
        final Contents copy = contents.remove(buffer);
        if (copy != null) free(copy);
    }

    static synchronized void onGpuWritable(int buffer) {
        forget(buffer);
        gpuWritable.add(buffer);
    }

    static synchronized void onDelete(int buffer) {
        forget(buffer);
        gpuWritable.remove(buffer);
    }

    public static synchronized boolean isKnown(int buffer) {
        return contents.containsKey(buffer);
    }

    public static synchronized boolean read(int buffer, long offset, ByteBuffer dst) {
        final long src = address(buffer, offset, dst.remaining());
        if (src != 0L) memCopy(src, memAddress(dst), dst.remaining());
        return src != 0L;
    }

    /** The caller frees the result. */
    public static synchronized @Nullable ByteBuffer copy(int buffer, long offset, int size) {
        final long src = address(buffer, offset, size);
        if (src == 0L) return null;
        final ByteBuffer dst = memAlloc(size);
        memCopy(src, memAddress0(dst), size);
        return dst;
    }

    private static long address(int buffer, long offset, long size) {
        final Contents copy = contents.getAndMoveToLast(buffer);
        return copy != null && copy.contains(offset, size) ? memAddress0(copy.bytes) + offset : 0L;
    }

    private static void free(Contents copy) {
        totalBytes -= copy.bytes.capacity();
        memFree(copy.bytes);
    }
}
