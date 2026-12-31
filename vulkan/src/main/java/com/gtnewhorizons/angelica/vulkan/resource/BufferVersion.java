package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.Memory;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

@Accessors(fluent = true)
public final class BufferVersion extends TrackedVersion implements Destroyable {

    static final class Copies extends TrackedVersion {}

    public record TexelView(long handle, long serial) {}

    static final int MAX_TEXEL_VIEWS = 64;
    private static final AtomicLong VIEW_SERIALS = new AtomicLong();

    private final Memory memory;
    private final Allocations.Buffer buffer;
    @Getter(AccessLevel.PACKAGE) private volatile @Nullable Copies copies;
    private volatile boolean shaderWritten;
    private volatile boolean writtenByCommand;
    private int writes;
    private long writtenFrom = Long.MAX_VALUE;
    private long writtenTo;
    private long[] viewKeys;
    private TexelView[] views;
    private int viewCount;

    private BufferVersion(Memory memory, Allocations.Buffer buffer) {
        this.memory = memory;
        this.buffer = buffer;
    }

    static @Nullable BufferVersion create(Memory memory, long size, MemoryClass memClass) {
        try {
            return new BufferVersion(memory, memory.allocate(size, memClass));
        } catch (VulkanException e) {
            if (Vk.isOutOfMemory(e.result())) return null;
            throw e;
        }
    }

    public long handle() {
        return buffer.handle();
    }

    public long size() {
        return buffer.size();
    }

    public TexelView texelView(int format, int usage, long offset, long range, Consumer<Destroyable> retire) {
        final long kind = (long) usage << 32 | format;
        TexelView[] full = null;
        final TexelView view;
        synchronized (buffer) {
            for (int i = 0; i < viewCount; i++) {
                if (viewKeys[i * 3] == kind && viewKeys[i * 3 + 1] == offset && viewKeys[i * 3 + 2] == range) return views[i];
            }
            view = new TexelView(memory.createTexelView(buffer.handle(), format, usage, offset, range), VIEW_SERIALS.incrementAndGet());
            if (viewCount == MAX_TEXEL_VIEWS) {
                full = Arrays.copyOf(views, viewCount);
                viewCount = 0;
            }
            if (views == null) {
                views = new TexelView[2];
                viewKeys = new long[views.length * 3];
            } else if (viewCount == views.length) {
                views = Arrays.copyOf(views, viewCount * 2);
                viewKeys = Arrays.copyOf(viewKeys, views.length * 3);
            }
            viewKeys[viewCount * 3] = kind;
            viewKeys[viewCount * 3 + 1] = offset;
            viewKeys[viewCount * 3 + 2] = range;
            views[viewCount++] = view;
        }
        if (full != null) retire.accept(destroyer(memory, full));
        return view;
    }

    private static Destroyable destroyer(Memory memory, TexelView[] retired) {
        return () -> {
            for (TexelView v : retired) {
                memory.destroyTexelView(v.handle());
            }
        };
    }

    public MemoryClass memClass() {
        return buffer.memClass();
    }

    long mapped() {
        return buffer.mapped();
    }

    boolean isHostVisible() {
        return buffer.mapped() != 0L;
    }

    boolean isCpuReadable() {
        return buffer.isCpuReadable();
    }

    synchronized Copies firstCopies() {
        if (copies == null) copies = new Copies();
        return copies;
    }

    void markWrittenByCommand() {
        writes++;
        if (!writtenByCommand) writtenByCommand = true;
    }

    void wrote(long offset, long bytes) {
        writes++;
        writtenFrom = Math.min(writtenFrom, offset);
        writtenTo = Math.max(writtenTo, offset + bytes);
    }

    public int writes() {
        return writes;
    }

    void forgetWrites() {
        writtenByCommand = false;
        writtenFrom = Long.MAX_VALUE;
        writtenTo = 0L;
    }

    boolean mayBeWritten(long offset, long bytes) {
        return writtenByCommand || writtenFrom < offset + bytes && offset < writtenTo;
    }

    public boolean isShaderWritten() {
        return shaderWritten;
    }

    void markShaderWritten() {
        if (!shaderWritten) shaderWritten = true;
    }

    @Override
    public void destroy() {
        synchronized (buffer) {
            for (int i = 0; i < viewCount; i++) {
                memory.destroyTexelView(views[i].handle());
            }
            viewCount = 0;
        }
        memory.free(buffer);
    }
}
