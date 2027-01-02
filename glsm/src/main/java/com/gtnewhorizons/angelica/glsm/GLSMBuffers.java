package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.AMDPinnedMemory;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_BUFFER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_VERTEX_INPUT;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.INDEXED_BUFFER_SLOTS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.acquireDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.releaseDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.requireContext;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMBuffers {

    private GLSMBuffers() {}

    private static final long UNSEEN_STORE = Long.MIN_VALUE;
    // ~size for immutable storage
    private static final Int2LongOpenHashMap bufferStores = new Int2LongOpenHashMap();
    static {
        bufferStores.defaultReturnValue(UNSEEN_STORE);
    }

    public static void glDeleteBuffers(int buffer) {
        rejectExitCapture();
        if (buffer == 0) return;
        invalidateDeletedBuffer(buffer);
        RENDER_BACKEND.deleteBuffers(buffer);
    }

    public static void glDeleteSync(long sync) {
        rejectExitCapture();
        RENDER_BACKEND.deleteSync(sync);
    }

    public static long glFenceSync(int condition, int flags) { rejectExitCapture(); return RENDER_BACKEND.fenceSync(condition, flags); }
    public static int glClientWaitSync(long sync, int flags, long timeout) { rejectExitCapture(); return RENDER_BACKEND.clientWaitSync(sync, flags, timeout); }
    public static void glWaitSync(long sync, int flags, long timeout) { rejectExitCapture(); RENDER_BACKEND.waitSync(sync, flags, timeout); }
    public static int glGetSynci(long sync, int pname, IntBuffer length) { rejectExitCapture(); return RENDER_BACKEND.getSynci(sync, pname, length); }

    public static void glDeleteBuffers(IntBuffer buffers) {
        rejectExitCapture();
        for (int i = buffers.position(); i < buffers.limit(); i++) {
            invalidateDeletedBuffer(buffers.get(i));
        }
        RENDER_BACKEND.deleteBuffers(buffers);
        RENDER_BACKEND.keepAlive(buffers);
    }

    public static void glDeleteBuffers(int[] buffers) {
        for (int buffer : buffers) {
            glDeleteBuffers(buffer);
        }
    }

    public static long bufferDeletes;

    private static void invalidateDeletedBuffer(int buffer) {
        final GLContextState glCtx = ctx();
        if (buffer == 0) return;
        bufferDeletes++;
        ProvokingVertexEmulation.onDelete(buffer);
        final boolean locked = acquireDrawLock();
        try {
            FfpExtendedAttribs.onDeleteBuffer(glCtx, buffer);
            if (glCtx.boundVBO == buffer) glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            if (glCtx.vaos.boundEBO == buffer) glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            if (glCtx.boundPixelUnpackBuffer == buffer) glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            if (glCtx.boundPixelPackBuffer == buffer) glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            if (glCtx.boundCopyReadBuffer == buffer) glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            if (glCtx.boundCopyWriteBuffer == buffer) glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            for (Int2IntMap.Entry e : glCtx.boundOtherBuffers.int2IntEntrySet()) {
                if (e.getIntValue() != buffer) continue;
                e.setValue(0);
                if (readsAtDraw(e.getIntKey())) glCtx.generations[GEN_BUFFER]++;
                RENDER_BACKEND.bindBuffer(e.getIntKey(), 0);
            }
            boolean indexed = clearIndexedBindings(glCtx.uniformBufferBindings, glCtx.uniformBufferRanges, buffer);
            indexed |= clearIndexedBindings(glCtx.storageBufferBindings, glCtx.storageBufferRanges, buffer);
            indexed |= clearIndexedBindings(glCtx.atomicCounterBufferBindings, glCtx.atomicCounterBufferRanges, buffer);
            indexed |= clearIndexedBindings(glCtx.transformFeedbackBufferBindings, glCtx.transformFeedbackBufferRanges, buffer);
            if (indexed) glCtx.generations[GEN_BUFFER]++;
            forgetStore(buffer);
            BufferContents.onDelete(buffer);

            glCtx.vaos.onDeleteBuffer(buffer, glCtx.clientAttribSavedArrays);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    private static boolean clearIndexedBindings(int[] bindings, long[] ranges, int buffer) {
        boolean cleared = false;
        for (int i = 0; i < INDEXED_BUFFER_SLOTS; i++) {
            if (bindings[i] != buffer) continue;
            bindings[i] = 0;
            ranges[i * 2] = 0L;
            ranges[i * 2 + 1] = 0L;
            cleared = true;
        }
        return cleared;
    }

    /** glBindBufferBase/Range also set the generic binding point, so they share this. */
    private static void trackBufferBinding(GLContextState glCtx, int target, int buffer) {
        if (target == GL15.GL_ARRAY_BUFFER) {
            // if (boundVBO == buffer) return; TODO figure out why this breaks switching async occlusion mode
            glCtx.boundVBO = buffer;
        } else if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) {
            if (glCtx.vaos.boundEBO != buffer) glCtx.generations[GEN_VERTEX_INPUT]++;
            glCtx.vaos.onBindEBO(buffer);
        } else if (target == GL21.GL_PIXEL_UNPACK_BUFFER) {
            glCtx.boundPixelUnpackBuffer = buffer;
        } else if (target == GL21.GL_PIXEL_PACK_BUFFER) {
            glCtx.boundPixelPackBuffer = buffer;
        } else if (target == GL31.GL_COPY_READ_BUFFER) {
            glCtx.boundCopyReadBuffer = buffer;
        } else if (target == GL31.GL_COPY_WRITE_BUFFER) {
            glCtx.boundCopyWriteBuffer = buffer;
        } else if (glCtx.boundOtherBuffers.put(target, buffer) != buffer && readsAtDraw(target)) {
            glCtx.generations[GEN_BUFFER]++;
        }
    }

    private static boolean readsAtDraw(int target) {
        return target == GL40.GL_DRAW_INDIRECT_BUFFER || target == GL43.GL_DISPATCH_INDIRECT_BUFFER || target == GLSMQueries.GL_PARAMETER_BUFFER;
    }

    static void bindBufferInternal(GLContextState glCtx, int target, int buffer) {
        if (isCachingEnabled()) trackBufferBinding(glCtx, target, buffer);
        RENDER_BACKEND.bindBuffer(target, buffer);
    }

    private static boolean isBufferTarget(int target) {
        return switch (target) {
            case GL15.GL_ARRAY_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER, GL21.GL_PIXEL_PACK_BUFFER, GL21.GL_PIXEL_UNPACK_BUFFER, GL30.GL_TRANSFORM_FEEDBACK_BUFFER,
                 GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, GL31.GL_TEXTURE_BUFFER, GL31.GL_UNIFORM_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER,
                 GL42.GL_ATOMIC_COUNTER_BUFFER, GL43.GL_DISPATCH_INDIRECT_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER, GL44.GL_QUERY_BUFFER, GLSMQueries.GL_PARAMETER_BUFFER,
                 AMDPinnedMemory.GL_EXTERNAL_VIRTUAL_MEMORY_BUFFER_AMD -> true;
            default -> false;
        };
    }

    public static void glBindBuffer(int target, int buffer) {
        rejectExitCapture();
        if (!isBufferTarget(target)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean locked = acquireDrawLock();
        try {
            RENDER_BACKEND.bindBuffer(target, buffer);
            trackBufferBinding(ctx(), target, buffer);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    private static boolean warnedUntrackedPixelBuffer;

    private static void warnUntrackedPixelBuffer(int binding, String name) {
        if (warnedUntrackedPixelBuffer || initConfig == null || !initConfig.isLwjglDebug()) return;
        final int actual = RENDER_BACKEND.getInteger(binding);
        if (actual == 0) return;
        warnedUntrackedPixelBuffer = true;
        LOGGER.warn("{} is bound to {} but GLSM's cache says 0; a call site bypassed GLSMBuffers.glBindBuffer", name, actual, new Throwable());
    }

    static void suspendPixelUnpackBuffer() {
        final GLContextState glCtx = ctx();
        final int bound = glCtx.boundPixelUnpackBuffer;
        if (bound != 0) {
            glCtx.suspendedPixelUnpackBuffer = bound;
            bindBufferInternal(glCtx, GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        } else {
            warnUntrackedPixelBuffer(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING, "GL_PIXEL_UNPACK_BUFFER");
        }
    }

    static void restorePixelUnpackBuffer(@Nullable Buffer pixels) {
        final GLContextState glCtx = ctx();
        final int suspended = glCtx.suspendedPixelUnpackBuffer;
        if (suspended != 0) {
            glCtx.suspendedPixelUnpackBuffer = 0;
            bindBufferInternal(glCtx, GL21.GL_PIXEL_UNPACK_BUFFER, suspended);
        }
        RENDER_BACKEND.keepAlive(pixels);
    }

    static void suspendPixelPackBuffer() {
        final GLContextState glCtx = ctx();
        final int bound = glCtx.boundPixelPackBuffer;
        if (bound != 0) {
            glCtx.suspendedPixelPackBuffer = bound;
            bindBufferInternal(glCtx, GL21.GL_PIXEL_PACK_BUFFER, 0);
        } else {
            warnUntrackedPixelBuffer(GL21.GL_PIXEL_PACK_BUFFER_BINDING, "GL_PIXEL_PACK_BUFFER");
        }
    }

    static void restorePixelPackBuffer(@Nullable Buffer pixels) {
        final GLContextState glCtx = ctx();
        final int suspended = glCtx.suspendedPixelPackBuffer;
        if (suspended != 0) {
            glCtx.suspendedPixelPackBuffer = 0;
            bindBufferInternal(glCtx, GL21.GL_PIXEL_PACK_BUFFER, suspended);
        }
        RENDER_BACKEND.keepAlive(pixels);
    }

    public static int glGenBuffers() {
        requireContext("glGenBuffers");
        return RENDER_BACKEND.genBuffers();
    }

    public static void glGenBuffers(IntBuffer buffers) {
        requireContext("glGenBuffers");
        for (int i = buffers.position(); i < buffers.limit(); i++) buffers.put(i, RENDER_BACKEND.genBuffers());
    }

    public static void glGenBuffers(int[] buffers) {
        requireContext("glGenBuffers");
        for (int i = 0; i < buffers.length; i++) buffers[i] = RENDER_BACKEND.genBuffers();
    }

    public static int glCreateBuffers() {
        requireContext("glCreateBuffers");
        return RENDER_BACKEND.createBuffers();
    }

    public static void glCreateBuffers(IntBuffer buffers) {
        requireContext("glCreateBuffers");
        for (int i = buffers.position(); i < buffers.limit(); i++) buffers.put(i, RENDER_BACKEND.createBuffers());
    }

    public static void glCreateBuffers(int[] buffers) {
        requireContext("glCreateBuffers");
        for (int i = 0; i < buffers.length; i++) buffers[i] = RENDER_BACKEND.createBuffers();
    }

    private static final int MAP_PERSISTENT_BIT = 0x40;

    static int bufferForTarget(GLContextState glCtx, int target) {
        if (target == GL15.GL_ARRAY_BUFFER) return glCtx.boundVBO;
        if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) return glCtx.vaos.boundEBO;
        if (target == GL31.GL_COPY_READ_BUFFER) return glCtx.boundCopyReadBuffer;
        if (target == GL31.GL_COPY_WRITE_BUFFER) return glCtx.boundCopyWriteBuffer;
        if (target == GL21.GL_PIXEL_UNPACK_BUFFER) return glCtx.boundPixelUnpackBuffer;
        if (target == GL21.GL_PIXEL_PACK_BUFFER) return glCtx.boundPixelPackBuffer;
        return glCtx.boundOtherBuffers.get(target);
    }

    private static void onBufferRespec(int target) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer != 0) onNamedBufferRespec(glCtx, buffer);
    }

    private static void onNamedBufferRespec(GLContextState glCtx, int buffer) {
        rejectExitCapture();
        final boolean locked = acquireDrawLock();
        try {
            if (!FfpExtendedAttribs.isEmpty()) FfpExtendedAttribs.onBufferRespecified(glCtx, buffer);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    static void wrote(int target) {
        final int buffer = bufferForTarget(ctx(), target);
        BufferContents.forget(buffer);
        onNamedBufferRespec(ctx(), buffer);
        ProvokingVertexEmulation.onWrite(buffer);
    }

    static void gpuWritable(int buffer) {
        if (buffer == 0) return;
        BufferContents.onGpuWritable(buffer);
        onNamedBufferRespec(ctx(), buffer);
        ProvokingVertexEmulation.onGpuWritable(buffer);
    }

    private static void wrote(int target, long offset, @Nullable Buffer data, long size) {
        wroteNamed(bufferForTarget(ctx(), target), offset, data, size);
    }

    private static void wroteNamed(int buffer, long offset, @Nullable Buffer data, long size) {
        final long src = address(data);
        BufferContents.write(buffer, offset, src, size);
        ProvokingVertexEmulation.onWrite(buffer, offset, src, size);
        RENDER_BACKEND.keepAlive(data);
    }

    private static void respecified(int target, int usage, @Nullable Buffer data, long size) {
        respecified(bufferForTarget(ctx(), target), target, usage, data, size);
    }

    private static void respecified(int buffer, int target, int usage, @Nullable Buffer data, long size) {
        final long src = address(data);
        final boolean copied = usage == GL15.GL_STATIC_DRAW || usage == GL15.GL_DYNAMIC_DRAW;
        if (replaceStore(buffer, size, size >= 0L && isUsage(usage))) storeContents(buffer, target, copied ? src : 0L, size, true);
        ProvokingVertexEmulation.onRespecify(buffer, target, src, size);
        RENDER_BACKEND.keepAlive(data);
    }

    private static void storageSpecified(int target, int flags, @Nullable Buffer data, long size) {
        final long src = address(data);
        final int buffer = bufferForTarget(ctx(), target);
        final boolean legal = size > 0L && isStorageFlags(flags);
        final boolean copied = legal && (flags & MAP_PERSISTENT_BIT) == 0;
        if (replaceStore(buffer, ~size, legal)) storeContents(buffer, target, copied ? src : 0L, size, (flags & GL44.GL_DYNAMIC_STORAGE_BIT) != 0);
        ProvokingVertexEmulation.onRespecify(buffer, target, src, size);
        RENDER_BACKEND.keepAlive(data);
    }

    private static void storeContents(int buffer, int target, long src, long size, boolean writable) {
        final boolean vertices = target == GL15.GL_ARRAY_BUFFER || target == GL15.GL_ELEMENT_ARRAY_BUFFER || target == 0;
        BufferContents.store(buffer, vertices && ctx().internalGlDepth == 0 ? src : 0L, size, writable);
    }

    // Class monitor: the draw lock is off while other contexts upload
    private static synchronized boolean replaceStore(int buffer, long store, boolean legal) {
        if (buffer == 0) return false;
        final long previous = bufferStores.get(buffer);
        if (previous < 0L && previous != UNSEEN_STORE) return false;
        if (legal) bufferStores.put(buffer, store);
        else bufferStores.remove(buffer);
        return true;
    }

    private static synchronized void forgetStore(int buffer) {
        bufferStores.remove(buffer);
    }

    private static boolean isUsage(int usage) {
        final int index = usage - GL15.GL_STREAM_DRAW;
        return index >= 0 && index <= GL15.GL_DYNAMIC_COPY - GL15.GL_STREAM_DRAW && (index & 3) != 3;
    }

    private static boolean isStorageFlags(int flags) {
        final int access = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT;
        if ((flags & ~(access | MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_DYNAMIC_STORAGE_BIT | GL44.GL_CLIENT_STORAGE_BIT)) != 0) return false;
        if ((flags & MAP_PERSISTENT_BIT) == 0) return (flags & GL44.GL_MAP_COHERENT_BIT) == 0;
        return (flags & access) != 0;
    }

    public static synchronized long getBufferSize(int buffer) {
        final long store = bufferStores.get(buffer);
        return store == UNSEEN_STORE ? -1L : store < 0L ? ~store : store;
    }

    private static long address(@Nullable Buffer data) {
        return data == null ? 0L : MemoryUtilities.memAddress(data);
    }

    static @Nullable ByteBuffer asBytes(@Nullable Buffer data) {
        if (data == null || data instanceof ByteBuffer) return (ByteBuffer) data;
        if (data instanceof ShortBuffer shorts) return MemoryUtilities.memByteBuffer(shorts);
        if (data instanceof IntBuffer ints) return MemoryUtilities.memByteBuffer(ints);
        if (data instanceof LongBuffer longs) return MemoryUtilities.memByteBuffer(longs);
        if (data instanceof FloatBuffer floats) return MemoryUtilities.memByteBuffer(floats);
        return MemoryUtilities.memByteBuffer((DoubleBuffer) data);
    }

    private static long bytes(ByteBuffer data) {
        return data == null ? 0L : data.remaining();
    }

    private static int mapAccessBits(int access) {
        return switch (access) {
            case GL15.GL_WRITE_ONLY -> GL30.GL_MAP_WRITE_BIT;
            case GL15.GL_READ_WRITE -> GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT;
            default -> GL30.GL_MAP_READ_BIT;
        };
    }

    private static void recordWriteMap(int target, long address, long offset, long length, int accessBits) {
        if (!ProvokingVertexEmulation.ENABLED || (accessBits & GL30.GL_MAP_WRITE_BIT) == 0) return;
        ProvokingVertexEmulation.onWriteMap(bufferForTarget(ctx(), target), address, offset, length, accessBits);
    }

    private static void onBufferMap(int target, int access, ByteBuffer buf, long length) {
        if (access == GL15.GL_READ_ONLY) return;
        recordWriteMap(target, MemoryUtilities.memAddress0(buf), 0L, length, mapAccessBits(access));
        onBufferWriteMap(target);
    }

    private static void onBufferMapRange(int target, int access, long address, long offset, long length) {
        if ((access & GL30.GL_MAP_WRITE_BIT) == 0) return;
        recordWriteMap(target, address, offset, length, access);
        if ((access & MAP_PERSISTENT_BIT) != 0) {
            gpuWritable(bufferForTarget(ctx(), target));
            return;
        }
        onBufferWriteMap(target);
    }

    private static void onBufferWriteMap(int target) {
        final GLContextState glCtx = ctx();
        final int buffer = bufferForTarget(glCtx, target);
        if (buffer == 0) return;
        BufferContents.forget(buffer);
        onNamedBufferRespec(glCtx, buffer);
    }

    private static void onBufferStorage(int target, int flags) {
        onBufferRespec(target);
        if ((flags & MAP_PERSISTENT_BIT) == 0) return;
        final int buffer = bufferForTarget(ctx(), target);
        if (!RENDER_BACKEND.isBufferImmutable(buffer)) gpuWritable(buffer);
    }

    public static void glBufferData(int target, long size, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, size, usage); respecified(target, usage, null, size); }
    public static void glBufferData(int target, ByteBuffer data, int usage) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferData(target, data, usage);
        respecified(target, usage, data, bytes(data));
    }
    public static void glBufferData(int target, ShortBuffer data, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, data, usage); respecified(target, usage, data, (long) data.remaining() << 1); }
    public static void glBufferData(int target, IntBuffer data, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, data, usage); respecified(target, usage, data, (long) data.remaining() << 2); }
    public static void glBufferData(int target, FloatBuffer data, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, data, usage); respecified(target, usage, data, (long) data.remaining() << 2); }
    public static void glBufferData(int target, DoubleBuffer data, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, data, usage); respecified(target, usage, data, (long) data.remaining() << 3); }
    public static void glBufferData(int target, LongBuffer data, int usage) { onBufferRespec(target); RENDER_BACKEND.bufferData(target, MemoryUtilities.memByteBuffer(data), usage); respecified(target, usage, data, (long) data.remaining() << 3); }
    public static void glBufferData(int target, int[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }
    public static void glBufferData(int target, float[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }
    public static void glBufferData(int target, short[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }
    public static void glBufferData(int target, long[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }
    public static void glBufferData(int target, double[] data, int usage) {
        glBufferDataCopied(target, copyOf(data), usage);
    }

    public static void nglBufferData(int target, long size, long data, int usage) {
        if (data == 0L) {
            glBufferData(target, size, usage);
            return;
        }
        glBufferData(target, MemoryUtilities.memByteBuffer(data, checkedSize(size)), usage);
    }

    public static void glBufferSubData(int target, long offset, ByteBuffer data) {
        onBufferRespec(target);
        RENDER_BACKEND.bufferSubData(target, offset, data);
        wrote(target, offset, data, bytes(data));
    }
    public static void glBufferSubData(int target, long offset, ShortBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); wrote(target, offset, data, (long) data.remaining() << 1); }
    public static void glBufferSubData(int target, long offset, IntBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); wrote(target, offset, data, (long) data.remaining() << 2); }
    public static void glBufferSubData(int target, long offset, FloatBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); wrote(target, offset, data, (long) data.remaining() << 2); }
    public static void glBufferSubData(int target, long offset, DoubleBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, data); wrote(target, offset, data, (long) data.remaining() << 3); }
    public static void glBufferSubData(int target, long offset, LongBuffer data) { onBufferRespec(target); RENDER_BACKEND.bufferSubData(target, offset, MemoryUtilities.memByteBuffer(data)); wrote(target, offset, data, (long) data.remaining() << 3); }
    public static void glBufferSubData(int target, long offset, short[] data) {
        glBufferSubDataCopied(target, offset, copyOf(data));
    }
    public static void glBufferSubData(int target, long offset, int[] data) {
        glBufferSubDataCopied(target, offset, copyOf(data));
    }
    public static void glBufferSubData(int target, long offset, long[] data) {
        glBufferSubDataCopied(target, offset, copyOf(data));
    }
    public static void glBufferSubData(int target, long offset, float[] data) {
        glBufferSubDataCopied(target, offset, copyOf(data));
    }
    public static void glBufferSubData(int target, long offset, double[] data) {
        glBufferSubDataCopied(target, offset, copyOf(data));
    }

    public static void nglBufferSubData(int target, long offset, long size, long data) { glBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data, checkedSize(size))); }

    public static ByteBuffer glMapBuffer(int target, int access) {
        rejectExitCapture();
        final ByteBuffer buf = RENDER_BACKEND.mapBuffer(target, access);
        if (buf != null) onBufferMap(target, access, buf, buf.capacity());
        return buf;
    }
    public static ByteBuffer glMapBuffer(int target, int access, ByteBuffer old_buffer) { return glMapBuffer(target, access); }
    public static ByteBuffer glMapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        rejectExitCapture();
        final ByteBuffer buf = RENDER_BACKEND.mapBuffer(target, access, length, old_buffer);
        if (buf != null) onBufferMap(target, access, buf, length);
        return buf;
    }
    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access) {
        rejectExitCapture();
        final ByteBuffer buf = RENDER_BACKEND.mapBufferRange(target, offset, length, access);
        if (buf != null) onBufferMapRange(target, access, MemoryUtilities.memAddress0(buf), offset, length);
        return buf;
    }
    public static ByteBuffer glMapBufferRange(int target, long offset, long length, int access, ByteBuffer old_buffer) { return glMapBufferRange(target, offset, length, access); }
    public static long glMapBufferRangeAddress(int target, long offset, long length, int access) {
        rejectExitCapture();
        final long address = RENDER_BACKEND.mapBufferRangeAddress(target, offset, length, access);
        if (address != 0L) onBufferMapRange(target, access, address, offset, length);
        return address;
    }
    public static void glFlushMappedBufferRange(int target, long offset, long length) {
        rejectExitCapture();
        RENDER_BACKEND.flushMappedBufferRange(target, offset, length);
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onFlush(bufferForTarget(ctx(), target), offset, length);
    }
    public static boolean glUnmapBuffer(int target) {
        rejectExitCapture();
        if (ProvokingVertexEmulation.ENABLED) ProvokingVertexEmulation.onUnmap(bufferForTarget(ctx(), target));
        return RENDER_BACKEND.unmapBuffer(target);
    }

    public static void glGetBufferSubData(int target, long offset, ByteBuffer data) {
        rejectExitCapture();
        if (!BufferContents.read(bufferForTarget(ctx(), target), offset, data)) RENDER_BACKEND.getBufferSubData(target, offset, data);
        RENDER_BACKEND.keepAlive(data);
    }
    public static void glGetBufferSubData(int target, long offset, ShortBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); RENDER_BACKEND.keepAlive(data); }
    public static void glGetBufferSubData(int target, long offset, IntBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); RENDER_BACKEND.keepAlive(data); }
    public static void glGetBufferSubData(int target, long offset, FloatBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); RENDER_BACKEND.keepAlive(data); }
    public static void glGetBufferSubData(int target, long offset, DoubleBuffer data) { rejectExitCapture(); RENDER_BACKEND.getBufferSubData(target, offset, data); RENDER_BACKEND.keepAlive(data); }
    public static void glGetBufferSubData(int target, long offset, LongBuffer data) { glGetBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data)); RENDER_BACKEND.keepAlive(data); }
    public static void glGetBufferSubData(int target, long offset, short[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 1);
        glGetBufferSubData(target, offset, copy);
        copy.asShortBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }
    public static void glGetBufferSubData(int target, long offset, int[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 2);
        glGetBufferSubData(target, offset, copy);
        copy.asIntBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }
    public static void glGetBufferSubData(int target, long offset, long[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 3);
        glGetBufferSubData(target, offset, copy);
        copy.asLongBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }
    public static void glGetBufferSubData(int target, long offset, float[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 2);
        glGetBufferSubData(target, offset, copy);
        copy.asFloatBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }
    public static void glGetBufferSubData(int target, long offset, double[] data) {
        final ByteBuffer copy = MemoryUtilities.memAlloc(data.length << 3);
        glGetBufferSubData(target, offset, copy);
        copy.asDoubleBuffer().get(data);
        MemoryUtilities.memFree(copy);
    }

    public static void nglGetBufferSubData(int target, long offset, long size, long data) { glGetBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data, checkedSize(size))); }

    public static int glGetBufferParameteri(int target, int pname) {
        rejectExitCapture();
        if (pname == GL15.GL_BUFFER_SIZE) {
            final long size = getBufferSize(bufferForTarget(ctx(), target));
            if (size >= 0L) return (int) Math.min(size, Integer.MAX_VALUE);
        }
        return RENDER_BACKEND.getBufferParameteri(target, pname);
    }
    public static int glGetBufferParameter(int target, int pname) { return glGetBufferParameteri(target, pname); }
    public static void glGetBufferParameter(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }
    public static void glGetBufferParameteriv(int target, int pname, IntBuffer params) { params.put(params.position(), glGetBufferParameteri(target, pname)); }
    public static void glGetBufferParameteriv(int target, int pname, int[] params) { params[0] = glGetBufferParameteri(target, pname); }

    public static void glBufferStorage(int target, long size, int flags) { onBufferStorage(target, flags); RENDER_BACKEND.bufferStorage(target, size, flags); storageSpecified(target, flags, null, size); }
    public static void glBufferStorage(int target, ByteBuffer data, int flags) { bufferStorage(target, data, flags); }
    public static void glBufferStorage(int target, ShortBuffer data, int flags) { bufferStorage(target, data, flags); }
    public static void glBufferStorage(int target, IntBuffer data, int flags) { bufferStorage(target, data, flags); }
    public static void glBufferStorage(int target, FloatBuffer data, int flags) { bufferStorage(target, data, flags); }
    public static void glBufferStorage(int target, DoubleBuffer data, int flags) { bufferStorage(target, data, flags); }
    private static void bufferStorage(int target, @Nullable Buffer data, int flags) {
        onBufferStorage(target, flags);
        final ByteBuffer bytes = asBytes(data);
        RENDER_BACKEND.bufferStorage(target, bytes, flags);
        storageSpecified(target, flags, data, bytes(bytes));
    }
    public static void glBufferStorage(int target, short[] data, int flags) {
        glBufferStorageCopied(target, copyOf(data), flags);
    }
    public static void glBufferStorage(int target, int[] data, int flags) {
        glBufferStorageCopied(target, copyOf(data), flags);
    }
    public static void glBufferStorage(int target, float[] data, int flags) {
        glBufferStorageCopied(target, copyOf(data), flags);
    }
    public static void glBufferStorage(int target, double[] data, int flags) {
        glBufferStorageCopied(target, copyOf(data), flags);
    }

    public static void glNamedBufferData(int buffer, long size, int usage) {
        onNamedBufferRespec(ctx(), buffer);
        RENDER_BACKEND.namedBufferData(buffer, size, usage);
        respecified(buffer, 0, usage, null, size);
    }
    public static void glNamedBufferData(int buffer, ByteBuffer data, int usage) { namedBufferData(buffer, data, usage); }
    public static void glNamedBufferData(int buffer, FloatBuffer data, int usage) {
        onNamedBufferRespec(ctx(), buffer);
        RENDER_BACKEND.namedBufferData(buffer, data, usage);
        respecified(buffer, 0, usage, data, (long) data.remaining() << 2);
    }
    public static void glNamedBufferData(int buffer, ShortBuffer data, int usage) { namedBufferData(buffer, data, usage); }
    public static void glNamedBufferData(int buffer, IntBuffer data, int usage) { namedBufferData(buffer, data, usage); }
    public static void glNamedBufferData(int buffer, LongBuffer data, int usage) { namedBufferData(buffer, data, usage); }
    public static void glNamedBufferData(int buffer, DoubleBuffer data, int usage) { namedBufferData(buffer, data, usage); }
    private static void namedBufferData(int buffer, @Nullable Buffer data, int usage) {
        onNamedBufferRespec(ctx(), buffer);
        final ByteBuffer bytes = asBytes(data);
        RENDER_BACKEND.namedBufferData(buffer, bytes, usage);
        respecified(buffer, 0, usage, data, bytes(bytes));
    }
    public static void glNamedBufferData(int buffer, short[] data, int usage) {
        glNamedBufferDataCopied(buffer, copyOf(data), usage);
    }
    public static void glNamedBufferData(int buffer, int[] data, int usage) {
        glNamedBufferDataCopied(buffer, copyOf(data), usage);
    }
    public static void glNamedBufferData(int buffer, long[] data, int usage) {
        glNamedBufferDataCopied(buffer, copyOf(data), usage);
    }
    public static void glNamedBufferData(int buffer, float[] data, int usage) {
        glNamedBufferDataCopied(buffer, copyOf(data), usage);
    }
    public static void glNamedBufferData(int buffer, double[] data, int usage) {
        glNamedBufferDataCopied(buffer, copyOf(data), usage);
    }

    public static void glNamedBufferSubData(int buffer, long offset, ByteBuffer data) { namedBufferSubData(buffer, offset, data); }
    public static void glNamedBufferSubData(int buffer, long offset, ShortBuffer data) { namedBufferSubData(buffer, offset, data); }
    public static void glNamedBufferSubData(int buffer, long offset, IntBuffer data) { namedBufferSubData(buffer, offset, data); }
    public static void glNamedBufferSubData(int buffer, long offset, LongBuffer data) { namedBufferSubData(buffer, offset, data); }
    public static void glNamedBufferSubData(int buffer, long offset, FloatBuffer data) { namedBufferSubData(buffer, offset, data); }
    public static void glNamedBufferSubData(int buffer, long offset, DoubleBuffer data) { namedBufferSubData(buffer, offset, data); }
    private static void namedBufferSubData(int buffer, long offset, @Nullable Buffer data) {
        onNamedBufferRespec(ctx(), buffer);
        final ByteBuffer bytes = asBytes(data);
        RENDER_BACKEND.namedBufferSubData(buffer, offset, bytes);
        wroteNamed(buffer, offset, data, bytes(bytes));
    }
    public static void glNamedBufferSubData(int buffer, long offset, short[] data) {
        glNamedBufferSubDataCopied(buffer, offset, copyOf(data));
    }
    public static void glNamedBufferSubData(int buffer, long offset, int[] data) {
        glNamedBufferSubDataCopied(buffer, offset, copyOf(data));
    }
    public static void glNamedBufferSubData(int buffer, long offset, long[] data) {
        glNamedBufferSubDataCopied(buffer, offset, copyOf(data));
    }
    public static void glNamedBufferSubData(int buffer, long offset, float[] data) {
        glNamedBufferSubDataCopied(buffer, offset, copyOf(data));
    }
    public static void glNamedBufferSubData(int buffer, long offset, double[] data) {
        glNamedBufferSubDataCopied(buffer, offset, copyOf(data));
    }

    public static void glClearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) { onBufferRespec(target); RENDER_BACKEND.clearBufferSubData(target, internalFormat, offset, size, format, type, data); wrote(target); RENDER_BACKEND.keepAlive(data); }
    public static void glClearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) { onBufferRespec(target); RENDER_BACKEND.clearBufferData(target, internalformat, format, type, data); wrote(target); RENDER_BACKEND.keepAlive(data); }
    public static boolean glIsBuffer(int buffer) { rejectExitCapture(); return RENDER_BACKEND.isBuffer(buffer); }
    public static void glCopyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        onBufferRespec(writeTarget);
        RENDER_BACKEND.copyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
        final GLContextState glCtx = ctx();
        final int written = bufferForTarget(glCtx, writeTarget);
        BufferContents.forget(written);
        ProvokingVertexEmulation.onCopy(glCtx, bufferForTarget(glCtx, readTarget), readOffset, written, writeOffset, size);
    }

    private static int checkedSize(long size) {
        if (size < 0 || size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Buffer range does not fit a ByteBuffer wrapper: " + size);
        }
        return (int) size;
    }

    private static void glBufferDataCopied(int target, ByteBuffer copy, int usage) {
        try {
            glBufferData(target, copy, usage);
        } finally {
            MemoryUtilities.memFree(copy);
        }
    }

    private static void glBufferSubDataCopied(int target, long offset, ByteBuffer copy) {
        try {
            glBufferSubData(target, offset, copy);
        } finally {
            MemoryUtilities.memFree(copy);
        }
    }

    private static void glBufferStorageCopied(int target, ByteBuffer copy, int flags) {
        try {
            glBufferStorage(target, copy, flags);
        } finally {
            MemoryUtilities.memFree(copy);
        }
    }

    private static void glNamedBufferDataCopied(int buffer, ByteBuffer copy, int usage) {
        try {
            glNamedBufferData(buffer, copy, usage);
        } finally {
            MemoryUtilities.memFree(copy);
        }
    }

    private static void glNamedBufferSubDataCopied(int buffer, long offset, ByteBuffer copy) {
        try {
            glNamedBufferSubData(buffer, offset, copy);
        } finally {
            MemoryUtilities.memFree(copy);
        }
    }

    private static ByteBuffer copyOf(short[] data) {
        final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 1);
        bb.asShortBuffer().put(data);
        return bb;
    }

    private static ByteBuffer copyOf(int[] data) {
        final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 2);
        bb.asIntBuffer().put(data);
        return bb;
    }

    private static ByteBuffer copyOf(long[] data) {
        final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 3);
        bb.asLongBuffer().put(data);
        return bb;
    }

    private static ByteBuffer copyOf(float[] data) {
        final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 2);
        bb.asFloatBuffer().put(data);
        return bb;
    }

    private static ByteBuffer copyOf(double[] data) {
        final ByteBuffer bb = MemoryUtilities.memAlloc(data.length << 3);
        bb.asDoubleBuffer().put(data);
        return bb;
    }

    private record IndexedLimits(int bindings, int offsetMask, int sizeMask) {}

    private static final IndexedLimits UNSUPPORTED = new IndexedLimits(0, 0, 0);
    private static IndexedLimits uniformLimits, storageLimits, atomicCounterLimits, feedbackLimits;

    private static IndexedLimits indexedLimits(int target) {
        final IndexedLimits limits = switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> uniformLimits;
            case GL43.GL_SHADER_STORAGE_BUFFER -> storageLimits;
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> atomicCounterLimits;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> feedbackLimits;
            default -> null;
        };
        return limits != null ? limits : loadIndexedLimits(target);
    }

    private static boolean supportsIndexedTarget(int target) {
        return RenderSystem.isGLES() || switch (target) {
            case GL43.GL_SHADER_STORAGE_BUFFER -> RenderSystem.supportsSSBO();
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> GLStateManager.capabilities.OpenGL42 || GLStateManager.capabilities.GL_ARB_shader_atomic_counters;
            default -> true;
        };
    }

    private static IndexedLimits loadIndexedLimits(int target) {
        if (!supportsIndexedTarget(target)) return UNSUPPORTED;
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> uniformLimits = new IndexedLimits(RENDER_BACKEND.getInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS), RENDER_BACKEND.getInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT) - 1, 0);
            case GL43.GL_SHADER_STORAGE_BUFFER -> storageLimits = new IndexedLimits(RENDER_BACKEND.getShaderStorageBindingLimit(), RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT) - 1, 0);
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> atomicCounterLimits = new IndexedLimits(RENDER_BACKEND.getInteger(GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS), Integer.BYTES - 1, 0);
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> feedbackLimits = new IndexedLimits(RENDER_BACKEND.getInteger(GL30.GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS), Integer.BYTES - 1, Integer.BYTES - 1);
            default -> null;
        };
    }

    private static IndexedLimits checkIndexedBinding(int target, int index) {
        final IndexedLimits limits = indexedLimits(target);
        if (limits == null) {
            recordError(GL11.GL_INVALID_ENUM);
            return null;
        }
        if (Integer.compareUnsigned(index, limits.bindings) >= 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return null;
        }
        return limits;
    }

    public static void glBindBufferBase(int target, int index, int buffer) {
        rejectExitCapture();
        if (checkIndexedBinding(target, index) == null) return;
        final boolean locked = acquireDrawLock();
        try {
            final GLContextState glCtx = ctx();
            RENDER_BACKEND.bindBufferBase(target, index, buffer);
            trackBufferBinding(glCtx, target, buffer);
            trackIndexedBufferBinding(glCtx, target, index, buffer, 0L, 0L);
            if (target != GL31.GL_UNIFORM_BUFFER) gpuWritable(buffer);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void glBindBufferRange(int target, int index, int buffer, long offset, long size) {
        rejectExitCapture();
        if (buffer == 0) {
            glBindBufferBase(target, index, 0);
            return;
        }
        if (size <= 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final IndexedLimits limits = checkIndexedBinding(target, index);
        if (limits == null) return;
        if (offset < 0 || (offset & limits.offsetMask) != 0 || (size & limits.sizeMask) != 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final boolean locked = acquireDrawLock();
        try {
            final GLContextState glCtx = ctx();
            RENDER_BACKEND.bindBufferRange(target, index, buffer, offset, size);
            trackBufferBinding(glCtx, target, buffer);
            trackIndexedBufferBinding(glCtx, target, index, buffer, offset, size);
            if (target != GL31.GL_UNIFORM_BUFFER) gpuWritable(buffer);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    private static int[] indexedBufferBindings(GLContextState glCtx, int target, int index) {
        if (index < 0 || index >= INDEXED_BUFFER_SLOTS) return null;
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> glCtx.uniformBufferBindings;
            case GL43.GL_SHADER_STORAGE_BUFFER -> glCtx.storageBufferBindings;
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> glCtx.atomicCounterBufferBindings;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> glCtx.transformFeedbackBufferBindings;
            default -> null;
        };
    }

    static long[] indexedBufferRanges(GLContextState glCtx, int target) {
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> glCtx.uniformBufferRanges;
            case GL43.GL_SHADER_STORAGE_BUFFER -> glCtx.storageBufferRanges;
            case GL42.GL_ATOMIC_COUNTER_BUFFER -> glCtx.atomicCounterBufferRanges;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER -> glCtx.transformFeedbackBufferRanges;
            default -> null;
        };
    }

    private static void trackIndexedBufferBinding(GLContextState glCtx, int target, int index, int buffer, long offset, long size) {
        final int[] bindings = indexedBufferBindings(glCtx, target, index);
        if (bindings == null) return;
        final long[] ranges = indexedBufferRanges(glCtx, target);
        if (bindings[index] != buffer || ranges[index * 2] != offset || ranges[index * 2 + 1] != size) glCtx.generations[GEN_BUFFER]++;
        bindings[index] = buffer;
        ranges[index * 2] = offset;
        ranges[index * 2 + 1] = size;
    }

    static int indexedBufferBinding(GLContextState glCtx, int target, int index) {
        final int[] bindings = indexedBufferBindings(glCtx, target, index);
        return bindings == null ? 0 : bindings[index];
    }

    public static int getIndexedBufferBinding(int target, int index) {
        if (isCachingEnabled()) {
            final int[] bindings = indexedBufferBindings(ctx(), target, index);
            if (bindings != null) return bindings[index];
        }
        return RENDER_BACKEND.getIndexedBufferBinding(target, index);
    }
    public static long nglMapBuffer(int target, int access) {
        rejectExitCapture();
        final ByteBuffer buf = RENDER_BACKEND.mapBuffer(target, access);
        if (buf != null) onBufferMap(target, access, buf, buf.capacity());
        return buf == null ? 0L : MemoryUtilities.memAddress0(buf);
    }

    public static void glMemoryBarrier(int barriers) { rejectExitCapture(); RENDER_BACKEND.memoryBarrier(barriers); }

    public static int getBoundVBO() {
        return ctx().boundVBO;
    }

    public static int getBoundCopyReadBuffer() {
        return ctx().boundCopyReadBuffer;
    }

    public static int getBoundCopyWriteBuffer() {
        return ctx().boundCopyWriteBuffer;
    }
}
