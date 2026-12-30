package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.Commands;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingUses;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.frame.UseState;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.BufferUpdatePolicy;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

public final class BufferRecorder implements RecorderLayer {

    static final long MAX_STAGED_BYTES = StreamingRing.CHUNK_BYTES;
    static final int VERSION_REPLACED = -1;

    private static final long CLEAR_BYTES = 256L * ClearPattern.TILE_BYTES;
    private static final long WORD_BYTES = 4L;
    private static final long NO_FILL = -1L;

    enum Uses { ALL, WRITES, COPIES }

    private final Recorders recorders;
    private final Recorder recorder;
    private final UseState target = new UseState();
    private final UseState sourceState = new UseState();
    private final BufferUpdatePolicy.Inputs inputs = new BufferUpdatePolicy.Inputs();
    private final StreamingRing.Slice slice = new StreamingRing.Slice();
    private final ClearPattern pattern = new ClearPattern();

    private @Nullable BufferVersion from;
    private long fromOffset;
    private boolean clearing;
    private long fillWord = NO_FILL;
    private long address;

    public BufferRecorder(Recorders recorders, Recorder recorder) {
        this.recorders = recorders;
        this.recorder = recorder;
        recorder.addLayer(this);
    }

    void serve() {
        recorder.serveRequests();
    }

    void retire(BufferVersion v) {
        recorders.retire(v, v);
        recorder.retired(v.size());
    }

    boolean isIdle(BufferVersion v) {
        return !isPending(v, Uses.ALL);
    }

    boolean isPending(BufferVersion v, Uses uses) {
        read(v, uses);
        return isOpen(uses) || !recorders.timeline().isComplete(point(uses));
    }

    void await(BufferVersion v, Uses uses, String label) {
        read(v, uses);
        if (isOpen(uses)) {
            recorders.flush(recorder, label);
            read(v, uses);
        }
        final long point = point(uses);
        if (!recorders.timeline().isComplete(point)) recorders.waitFor(point);
    }

    private void read(BufferVersion v, Uses uses) {
        final TrackedVersion tracked = uses == Uses.COPIES ? v.copies() : v;
        if (tracked == null) target.clear();
        else VersionUses.read(tracked, target);
    }

    private boolean isOpen(Uses uses) {
        return uses == Uses.ALL ? target.used : target.pendingWrite;
    }

    private long point(Uses uses) {
        return uses == Uses.ALL ? target.lastUse : target.lastWrite;
    }

    int write(BufferObject to, long offset, long bytes, long source) {
        address = source;
        return apply(to, offset, bytes);
    }

    int copy(BufferVersion source, long sourceOffset, BufferObject to, long offset, long bytes) {
        from = source;
        fromOffset = sourceOffset;
        try {
            return apply(to, offset, bytes);
        } finally {
            from = null;
        }
    }

    int clear(BufferObject to, long offset, long bytes, int internalFormat, int format, int type, @Nullable ByteBuffer data) {
        pattern.set(internalFormat, format, type, data);
        fillWord = offset % WORD_BYTES == 0L && bytes % WORD_BYTES == 0L ? pattern.fillWord() : NO_FILL;
        clearing = true;
        try {
            return apply(to, offset, bytes);
        } finally {
            clearing = false;
            fillWord = NO_FILL;
        }
    }

    private int apply(BufferObject to, long offset, long bytes) {
        final BufferVersion v = to.current();
        boolean renamable = to.renamable();
        try {
            while (true) {
                VersionUses.read(v, target);
                if (from != null) VersionUses.read(from, sourceState);
                final BufferUpdatePolicy.Path path = choose(v, renamable, offset, bytes);
                if (path != BufferUpdatePolicy.Path.RENAME) {
                    v.wrote(offset, bytes);
                    writeInPlace(v, offset, bytes, path);
                    return GL11.GL_NO_ERROR;
                }
                if (rename(to, v)) return GL11.GL_NO_ERROR;
                renamable = false;
            }
        } catch (VulkanException e) {
            if (!Vk.isOutOfMemory(e.result())) throw e;
            return GL11.GL_OUT_OF_MEMORY;
        }
    }

    private BufferUpdatePolicy.Path choose(BufferVersion v, boolean renamable, long offset, long bytes) {
        final BufferUpdatePolicy.Inputs in = inputs;
        in.mapped = writesDirectly(v);
        in.undefined = !v.mayBeWritten(offset, bytes);
        in.mutable = renamable;
        in.size = v.size();
        in.used = target.used;
        in.referenced = target.usedByFrame;
        in.busy = !(from == null && in.mapped && in.undefined) && !recorders.timeline().isComplete(target.lastUse);
        in.cpuSource = from == null;
        in.sourceWritten = from != null && sourceState.writtenByFrame;
        return BufferUpdatePolicy.choose(in, bytes);
    }

    private boolean writesDirectly(BufferVersion v) {
        return v.isHostVisible() && !(clearing && v.memClass() == MemoryClass.DEVICE);
    }

    private void writeInPlace(BufferVersion v, long offset, long bytes, BufferUpdatePolicy.Path path) {
        switch (path) {
            case MAPPED_WRITE -> writeMapped(v, offset, bytes);
            case HOISTED_COPY -> hoisted(v, offset, bytes, false);
            case HOISTED_COPY_AFTER_SUBMITS -> hoisted(v, offset, bytes, true);
            case INLINE_COPY -> inline(v, offset, bytes);
            case RENAME -> throw new IllegalArgumentException("a rename is not in place");
        }
    }

    private boolean rename(BufferObject to, BufferVersion v) {
        final long bytes = v.size();
        final BufferVersion next = BufferVersion.create(to.memory(), bytes, v.memClass());
        if (next == null) return false;
        next.wrote(0L, bytes);
        boolean written = false;
        try {
            if (from == null && writesDirectly(next)) writeMapped(next, 0L, bytes);
            else hoisted(next, 0L, bytes, false);
            written = true;
            to.replace(this, next);
        } finally {
            if (!written) retire(next);
        }
        return true;
    }

    private void writeMapped(BufferVersion v, long offset, long bytes) {
        writeHost(v.mapped() + offset, bytes);
        recorder.counters().upload(bytes);
    }

    private void hoisted(BufferVersion v, long offset, long bytes, boolean afterEarlierSubmits) {
        if (from == null) stage(bytes);
        final Commands commands = recorder.uploads().begin(from, v, afterEarlierSubmits);
        if (commands == null) throw replaced();
        markCopies(v);
        recorder.worked(1);
        if (from != null) record(commands.cmd(), from.handle(), fromOffset, v.handle(), offset, bytes);
        else recordStaged(commands.cmd(), v, offset, bytes);
        recorder.counters().upload(bytes);
    }

    private void markCopies(BufferVersion v) {
        if (!v.isHostVisible()) return;
        final BufferVersion.Copies copies = v.copies();
        recorder.uses().write(copies == null ? v.firstCopies() : copies);
    }

    private void inline(BufferVersion v, long offset, long bytes) {
        if (from == null) stage(bytes);
        final RecordingUses uses = recorder.uses();
        if (from != null && !uses.read(from) || !uses.write(v)) throw replaced();
        markCopies(v);
        final VkCommandBuffer cmd = recorder.commands().outsideRendering();
        BarrierBatch.beforeCopies(cmd);
        if (from != null) record(cmd, from.handle(), fromOffset, v.handle(), offset, bytes);
        else recordStaged(cmd, v, offset, bytes);
        BarrierBatch.afterCopies(cmd);
        recorder.counters().upload(bytes);
        recorder.worked(1);
    }

    private static IllegalStateException replaced() {
        return new IllegalStateException("a buffer version was retired while its buffer was locked");
    }

    private void stage(long bytes) {
        if (fillWord != NO_FILL) return;
        final long staged = stagedBytes(bytes);
        recorder.staging().alloc(staged, StreamingRing.DEFAULT_ALIGNMENT, slice);
        writeHost(slice.address(), staged);
    }

    private long stagedBytes(long bytes) {
        return clearing ? Math.min(CLEAR_BYTES, bytes) : bytes;
    }

    private void writeHost(long destination, long bytes) {
        if (clearing) pattern.write(destination, bytes);
        else MemoryUtil.memCopy(address, destination, bytes);
    }

    private void recordStaged(VkCommandBuffer cmd, BufferVersion v, long offset, long bytes) {
        if (fillWord != NO_FILL) {
            VK10.vkCmdFillBuffer(cmd, v.handle(), offset, bytes, (int) fillWord);
            return;
        }
        final long staged = stagedBytes(bytes);
        for (long done = 0L; done < bytes; done += staged) {
            record(cmd, slice.buffer().handle(), slice.offset(), v.handle(), offset + done, Math.min(staged, bytes - done));
        }
    }

    private static void record(VkCommandBuffer cmd, long source, long sourceOffset, long destination, long offset, long bytes) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
            region.get(0).srcOffset(sourceOffset).dstOffset(offset).size(bytes);
            VK10.vkCmdCopyBuffer(cmd, source, destination, region);
        }
    }

    int readBack(BufferVersion v, long offset, long bytes, long destination) {
        try {
            for (long done = 0L; done < bytes; done += MAX_STAGED_BYTES) {
                if (!readPiece(v, offset + done, Math.min(MAX_STAGED_BYTES, bytes - done), destination + done)) return VERSION_REPLACED;
            }
            return GL11.GL_NO_ERROR;
        } catch (VulkanException e) {
            if (!Vk.isOutOfMemory(e.result())) throw e;
            return GL11.GL_OUT_OF_MEMORY;
        }
    }

    private boolean readPiece(BufferVersion v, long offset, long bytes, long destination) {
        final Allocations.Buffer readback = recorders.acquireReadback(bytes);
        boolean finished = false;
        try {
            final boolean alive = recorder.uses().read(v);
            if (alive) {
                final VkCommandBuffer cmd = recorder.commands().outsideRendering();
                BarrierBatch.beforeCopies(cmd);
                record(cmd, v.handle(), offset, readback.handle(), 0L, bytes);
                BarrierBatch.afterCopies(cmd);
                recorders.waitFor(recorders.flush(recorder, "buffer readback"));
                MemoryUtil.memCopy(readback.mapped(), destination, bytes);
            }
            finished = true;
            return alive;
        } finally {
            if (finished) recorders.releaseReadback(readback);
            else recorders.retireAfterOpenRecordings(() -> recorders.releaseReadback(readback));
        }
    }

    @Override
    public void destroy() {
        pattern.free();
    }
}
