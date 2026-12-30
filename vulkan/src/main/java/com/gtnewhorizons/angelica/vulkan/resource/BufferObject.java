package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.Memory;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClassPolicy;
import com.gtnewhorizons.angelica.vulkan.resource.BufferRecorder.Uses;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

@Accessors(fluent = true)
public final class BufferObject implements Destroyable {

    private static final AtomicLong SERIALS = new AtomicLong();

    private static final int MUTABLE_FLAGS = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_DYNAMIC_STORAGE_BIT;
    private static final int STORAGE_BITS = MUTABLE_FLAGS | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_CLIENT_STORAGE_BIT;
    private static final int STORAGE_CHECKED_BITS = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
    private static final int INVALIDATE_BITS = GL30.GL_MAP_INVALIDATE_RANGE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT;
    private static final int NO_READ_BITS = INVALIDATE_BITS | GL30.GL_MAP_UNSYNCHRONIZED_BIT;
    private static final int ACCESS_BITS = STORAGE_CHECKED_BITS | NO_READ_BITS | GL30.GL_MAP_FLUSH_EXPLICIT_BIT;

    private static final int WAIT = -2;
    private static final int READ_BACK = -3;

    private final long serial = SERIALS.incrementAndGet();
    @Getter(AccessLevel.PACKAGE) private final Memory memory;
    @Getter private volatile @Nullable BufferVersion current;
    private long size;
    private int usage = GL15.GL_STATIC_DRAW;
    private int storageFlags;
    private boolean immutable;
    private boolean deleted;

    private long mapPointer;
    private long mapOffset;
    private long mapLength;
    private int mapAccess;
    private long staging;

    public BufferObject(Memory memory) {
        this.memory = memory;
    }

    public synchronized long size() {
        return size;
    }

    public static long commandSourceSize(@Nullable BufferObject b) {
        if (b == null) return -1L;
        synchronized (b) {
            return b.blocksAccess() ? -1L : b.size;
        }
    }

    public synchronized int usage() {
        return usage;
    }

    public synchronized int storageFlags() {
        return storageFlags;
    }

    public synchronized boolean isMapped() {
        return mapPointer != 0L;
    }

    public synchronized int mapAccess() {
        return mapAccess;
    }

    public synchronized long mapOffset() {
        return mapOffset;
    }

    public synchronized long mapLength() {
        return mapLength;
    }

    public synchronized long mapPointer() {
        return mapPointer;
    }

    public synchronized boolean isImmutable() {
        return immutable;
    }

    boolean renamable() {
        return !immutable && (mapPointer == 0L || staging != 0L);
    }

    public @Nullable BufferVersion read(Recorder r) {
        BufferVersion v;
        do {
            v = current;
            if (v == null) return null;
        } while (!r.uses().read(v));
        return v;
    }

    public @Nullable BufferVersion copyWrite(Recorder r) {
        BufferVersion v;
        do {
            v = current;
            if (v == null) return null;
        } while (!r.uses().write(v));
        v.markWrittenByCommand();
        return v;
    }

    public @Nullable BufferVersion shaderWrite(Recorder r) {
        BufferVersion v;
        boolean used;
        boolean usedUntracked;
        do {
            v = current;
            if (v == null) return null;
            used = r.uses().usedInFrame(v);
            usedUntracked = !v.isShaderWritten() && VersionUses.isUsed(v);
        } while (!r.uses().write(v));
        v.markWrittenByCommand();
        v.markShaderWritten();
        final ResourceAccessTracker storage = r.commands().storage();
        if (usedUntracked || used && !storage.isTracked(v)) storage.adopt(v);
        return v;
    }

    private @Nullable BufferVersion ready(BufferRecorder r) {
        r.serve();
        return current;
    }

    public int data(BufferRecorder r, long bytes, long source, int glUsage) {
        if (bytes < 0L) return GL11.GL_INVALID_VALUE;
        if (!isUsage(glUsage)) return GL11.GL_INVALID_ENUM;
        r.serve();
        synchronized (this) {
            if (immutable) return GL11.GL_INVALID_OPERATION;
            if (deleted) return GL11.GL_NO_ERROR;
            final MemoryClass wanted = MemoryClassPolicy.forBufferData(glUsage);
            if (canReuse(r, bytes, wanted)) {
                endMap();
                current.forgetWrites();
            } else if (!respecify(r, bytes, wanted)) {
                return GL11.GL_OUT_OF_MEMORY;
            }
            usage = glUsage;
            storageFlags = MUTABLE_FLAGS;
            if (source == 0L || bytes == 0L) return GL11.GL_NO_ERROR;
            if (bytes <= BufferRecorder.MAX_STAGED_BYTES) return r.write(this, 0L, bytes, source);
        }
        return writePieces(r, 0L, bytes, source, 0L);
    }

    private boolean canReuse(BufferRecorder r, long bytes, MemoryClass wanted) {
        final BufferVersion v = current;
        return v != null && v.size() == bytes && v.memClass() == wanted && r.isIdle(v);
    }

    private boolean respecify(BufferRecorder r, long bytes, MemoryClass memClass) {
        final BufferVersion next = bytes == 0L ? null : BufferVersion.create(memory, bytes, memClass);
        if (next == null && bytes != 0L) return false;
        endMap();
        size = bytes;
        replace(r, next);
        return true;
    }

    void replace(BufferRecorder r, @Nullable BufferVersion next) {
        final BufferVersion old = current;
        current = next;
        if (old != null) r.retire(old);
    }

    public int storage(BufferRecorder r, long bytes, long source, int flags) {
        if (bytes <= 0L || (flags & ~STORAGE_BITS) != 0) return GL11.GL_INVALID_VALUE;
        if ((flags & GL44.GL_MAP_PERSISTENT_BIT) != 0 && (flags & (GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT)) == 0) return GL11.GL_INVALID_VALUE;
        if ((flags & GL44.GL_MAP_COHERENT_BIT) != 0 && (flags & GL44.GL_MAP_PERSISTENT_BIT) == 0) return GL11.GL_INVALID_VALUE;
        r.serve();
        synchronized (this) {
            if (immutable) return GL11.GL_INVALID_OPERATION;
            if (deleted) return GL11.GL_NO_ERROR;
            if (!respecify(r, bytes, MemoryClassPolicy.forBufferStorage(flags))) return GL11.GL_OUT_OF_MEMORY;
            immutable = true;
            storageFlags = flags;
            usage = GL15.GL_DYNAMIC_DRAW;
            if (source == 0L) return GL11.GL_NO_ERROR;
            if (bytes <= BufferRecorder.MAX_STAGED_BYTES) return r.write(this, 0L, bytes, source);
        }
        return writePieces(r, 0L, bytes, source, 0L);
    }

    public int subData(BufferRecorder r, long offset, long source, long bytes) {
        while (true) {
            final BufferVersion v = ready(r);
            synchronized (this) {
                if (!inRange(offset, bytes)) return GL11.GL_INVALID_VALUE;
                if (mappedWithin(offset, bytes)) return GL11.GL_INVALID_OPERATION;
                if (immutable && (storageFlags & GL44.GL_DYNAMIC_STORAGE_BIT) == 0) return GL11.GL_INVALID_OPERATION;
                if (bytes == 0L) return GL11.GL_NO_ERROR;
                if (current != v) continue;
                if (bytes <= BufferRecorder.MAX_STAGED_BYTES) return r.write(this, offset, bytes, source);
            }
            return writePieces(r, offset, bytes, source, 0L);
        }
    }

    private int writePieces(BufferRecorder r, long offset, long bytes, long source, long stagingOrZero) {
        long done = 0L;
        while (done < bytes) {
            final BufferVersion v = ready(r);
            final long piece = Math.min(BufferRecorder.MAX_STAGED_BYTES, bytes - done);
            synchronized (this) {
                if (!inRange(offset + done, piece) || stagingOrZero != 0L && staging != stagingOrZero) return GL11.GL_NO_ERROR;
                if (current != v) continue;
                if (done == 0L && piece < bytes && bytes == size) orphan(r);
                final int error = r.write(this, offset + done, piece, source + done);
                if (error != GL11.GL_NO_ERROR) return error;
            }
            done += piece;
        }
        return GL11.GL_NO_ERROR;
    }

    private void orphan(BufferRecorder r) {
        if (!renamable() || r.isIdle(current)) return;
        final BufferVersion next = BufferVersion.create(memory, size, current.memClass());
        if (next == null) return;
        replace(r, next);
    }

    public static int copy(BufferRecorder r, BufferObject from, BufferObject to, long readOffset, long writeOffset, long bytes) {
        final BufferObject first = from.serial <= to.serial ? from : to;
        while (true) {
            final BufferVersion target = to.ready(r);
            final BufferVersion source = from.current;
            synchronized (first) {
                synchronized (first == from ? to : from) {
                    if (from.blocksAccess() || to.blocksAccess()) return GL11.GL_INVALID_OPERATION;
                    if (!from.inRange(readOffset, bytes) || !to.inRange(writeOffset, bytes)) return GL11.GL_INVALID_VALUE;
                    if (from == to && readOffset < writeOffset + bytes && writeOffset < readOffset + bytes) return GL11.GL_INVALID_VALUE;
                    if (bytes == 0L) return GL11.GL_NO_ERROR;
                    if (from.current != source || to.current != target) continue;
                    return r.copy(source, readOffset, to, writeOffset, bytes);
                }
            }
        }
    }

    public int clear(BufferRecorder r, int internalFormat, long offset, long bytes, int format, int type, @Nullable ByteBuffer data) {
        while (true) {
            final BufferVersion v = ready(r);
            synchronized (this) {
                if (!inRange(offset, bytes)) return GL11.GL_INVALID_VALUE;
                if (mappedWithin(offset, bytes)) return GL11.GL_INVALID_OPERATION;
                if (current == v) return fill(r, internalFormat, offset, bytes, format, type, data);
            }
        }
    }

    private int fill(BufferRecorder r, int internalFormat, long offset, long bytes, int format, int type, @Nullable ByteBuffer data) {
        final int error = ClearPattern.check(internalFormat, format, type);
        if (error != GL11.GL_NO_ERROR) return error;
        final int element = ClearPattern.elementSize(internalFormat);
        if (offset % element != 0L || bytes % element != 0L) return GL11.GL_INVALID_VALUE;
        return bytes == 0L ? GL11.GL_NO_ERROR : r.clear(this, offset, bytes, internalFormat, format, type, data);
    }

    public int getSubData(BufferRecorder r, long offset, long destination, long bytes) {
        BufferVersion waitedFor = null;
        while (true) {
            final BufferVersion v = ready(r);
            synchronized (this) {
                if (!inRange(offset, bytes)) return GL11.GL_INVALID_VALUE;
                if (blocksAccess()) return GL11.GL_INVALID_OPERATION;
                if (bytes == 0L) return GL11.GL_NO_ERROR;
                if (current != v) continue;
                if (v.isCpuReadable() && (v == waitedFor || !r.isPending(v, Uses.WRITES))) {
                    MemoryUtil.memCopy(v.mapped() + offset, destination, bytes);
                    return GL11.GL_NO_ERROR;
                }
            }
            if (v.isCpuReadable()) {
                r.await(v, Uses.WRITES, "buffer readback");
                waitedFor = v;
            } else {
                final int result = r.readBack(v, offset, bytes, destination);
                if (result != BufferRecorder.VERSION_REPLACED) return result;
            }
        }
    }

    public int mapRange(BufferRecorder r, long offset, long length, int access) {
        BufferVersion waitedFor = null;
        while (true) {
            final BufferVersion v = ready(r);
            int result = map(r, v, offset, length, access, v == waitedFor);
            if (result == WAIT) {
                r.await(v, usesToAwait(access), "buffer map");
                waitedFor = v;
                continue;
            }
            if (result == READ_BACK) result = mapReadBack(r, v, offset, length, access);
            if (result != BufferRecorder.VERSION_REPLACED) return result;
        }
    }

    private static Uses usesToAwait(int access) {
        if ((access & GL30.GL_MAP_UNSYNCHRONIZED_BIT) != 0) return Uses.COPIES;
        return (access & GL30.GL_MAP_WRITE_BIT) != 0 ? Uses.ALL : Uses.WRITES;
    }

    private synchronized int map(BufferRecorder r, @Nullable BufferVersion expected, long offset, long length, int access, boolean waited) {
        final int error = checkMap(offset, length, access);
        if (error != GL11.GL_NO_ERROR) return error;
        if (current != expected) return BufferRecorder.VERSION_REPLACED;
        if ((access & GL30.GL_MAP_INVALIDATE_BUFFER_BIT) != 0) orphan(r);
        final BufferVersion v = current;
        final boolean invalidate = (access & INVALIDATE_BITS) != 0;
        final boolean written = v.mayBeWritten(offset, length);
        if (!isDirect(v, access)) return invalidate || !written ? mapStaged(offset, length, access) : READ_BACK;
        if (waited || !written || !r.isPending(v, usesToAwait(access))) {
            if ((access & GL30.GL_MAP_WRITE_BIT) != 0) v.wrote(offset, length);
            setMap(v.mapped() + offset, offset, length, access);
            return GL11.GL_NO_ERROR;
        }
        return invalidate && (access & GL44.GL_MAP_PERSISTENT_BIT) == 0 ? mapStaged(offset, length, access) : WAIT;
    }

    private static boolean isDirect(BufferVersion v, int access) {
        if (!v.isHostVisible()) return false;
        return (access & GL30.GL_MAP_READ_BIT) == 0 || (access & GL44.GL_MAP_PERSISTENT_BIT) != 0 || v.isCpuReadable();
    }

    private int checkMap(long offset, long length, int access) {
        if (offset < 0L || length < 0L) return GL11.GL_INVALID_VALUE;
        if (length == 0L) return GL11.GL_INVALID_OPERATION;
        if ((access & ~ACCESS_BITS) != 0) return GL11.GL_INVALID_VALUE;
        if ((access & (GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT)) == 0) return GL11.GL_INVALID_OPERATION;
        if ((access & GL30.GL_MAP_READ_BIT) != 0 && (access & NO_READ_BITS) != 0) return GL11.GL_INVALID_OPERATION;
        if ((access & GL30.GL_MAP_FLUSH_EXPLICIT_BIT) != 0 && (access & GL30.GL_MAP_WRITE_BIT) == 0) return GL11.GL_INVALID_OPERATION;
        if ((access & STORAGE_CHECKED_BITS & ~storageFlags) != 0) return GL11.GL_INVALID_OPERATION;
        if (!inRange(offset, length)) return GL11.GL_INVALID_VALUE;
        return isMapped() ? GL11.GL_INVALID_OPERATION : GL11.GL_NO_ERROR;
    }

    private int mapStaged(long offset, long length, int access) {
        final long block = MemoryUtil.nmemAlloc(length);
        if (block == 0L) return GL11.GL_OUT_OF_MEMORY;
        staging = block;
        setMap(block, offset, length, access);
        return GL11.GL_NO_ERROR;
    }

    private int mapReadBack(BufferRecorder r, BufferVersion v, long offset, long length, int access) {
        final long block = MemoryUtil.nmemAlloc(length);
        if (block == 0L) return GL11.GL_OUT_OF_MEMORY;
        int result = GL11.GL_OUT_OF_MEMORY;
        try {
            result = r.readBack(v, offset, length, block);
            if (result == GL11.GL_NO_ERROR) result = adoptBlock(v, block, offset, length, access);
        } finally {
            if (result != GL11.GL_NO_ERROR) MemoryUtil.nmemFree(block);
        }
        return result;
    }

    private synchronized int adoptBlock(BufferVersion v, long block, long offset, long length, int access) {
        final int error = checkMap(offset, length, access);
        if (error != GL11.GL_NO_ERROR) return error;
        if (current != v) return BufferRecorder.VERSION_REPLACED;
        staging = block;
        setMap(block, offset, length, access);
        return GL11.GL_NO_ERROR;
    }

    private void setMap(long pointer, long offset, long length, int access) {
        mapPointer = pointer;
        mapOffset = offset;
        mapLength = length;
        mapAccess = access;
    }

    public int flushMappedRange(BufferRecorder r, long offset, long length) {
        final long block;
        final long start;
        synchronized (this) {
            if (offset < 0L || length < 0L) return GL11.GL_INVALID_VALUE;
            if (!isMapped() || (mapAccess & GL30.GL_MAP_FLUSH_EXPLICIT_BIT) == 0) return GL11.GL_INVALID_OPERATION;
            if (offset > mapLength - length) return GL11.GL_INVALID_VALUE;
            block = staging;
            start = mapOffset;
        }
        return block == 0L ? GL11.GL_NO_ERROR : writePieces(r, start + offset, length, block + offset, block);
    }

    public int unmap(BufferRecorder r) {
        final long block;
        final long start;
        final long length;
        synchronized (this) {
            if (!isMapped()) return GL11.GL_INVALID_OPERATION;
            final boolean writeBack = (mapAccess & (GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT)) == GL30.GL_MAP_WRITE_BIT;
            block = writeBack ? staging : 0L;
            start = mapOffset;
            length = mapLength;
        }
        final int error = block == 0L ? GL11.GL_NO_ERROR : writePieces(r, start, length, block, block);
        synchronized (this) {
            endMap();
        }
        return error;
    }

    public synchronized void delete(BufferRecorder r) {
        deleted = true;
        endMap();
        size = 0L;
        replace(r, null);
    }

    @Override
    public synchronized void destroy() {
        endMap();
        size = 0L;
        final BufferVersion old = current;
        current = null;
        if (old != null) old.destroy();
    }

    private void endMap() {
        if (staging != 0L) MemoryUtil.nmemFree(staging);
        staging = 0L;
        setMap(0L, 0L, 0L, 0);
    }

    private boolean inRange(long offset, long bytes) {
        return offset >= 0L && bytes >= 0L && offset <= size - bytes;
    }

    private boolean blocksAccess() {
        return isMapped() && (mapAccess & GL44.GL_MAP_PERSISTENT_BIT) == 0;
    }

    private boolean mappedWithin(long offset, long bytes) {
        return blocksAccess() && offset < mapOffset + mapLength && mapOffset < offset + bytes;
    }

    private static boolean isUsage(int glUsage) {
        return switch (glUsage) {
            case GL15.GL_STREAM_DRAW, GL15.GL_STREAM_READ, GL15.GL_STREAM_COPY, GL15.GL_STATIC_DRAW, GL15.GL_STATIC_READ, GL15.GL_STATIC_COPY, GL15.GL_DYNAMIC_DRAW, GL15.GL_DYNAMIC_READ, GL15.GL_DYNAMIC_COPY -> true;
            default -> false;
        };
    }
}
