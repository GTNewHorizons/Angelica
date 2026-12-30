package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Binding;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.util.Arrays;
import java.util.List;

public final class VertexInputBinder {

    static final int BINDINGS = VertexInputLayout.MAX_BINDINGS;
    private static final int UNKNOWN = -1;

    private final CommandRecorder commands;
    private long generation;

    final long[] buffers = new long[BINDINGS];
    final long[] offsets = new long[BINDINGS];
    final int[] strides = new int[BINDINGS];
    private final long[] boundBuffers = new long[BINDINGS];
    private final long[] boundOffsets = new long[BINDINGS];
    private final int[] boundStrides = new int[BINDINGS];

    public VertexInputBinder(CommandRecorder commands) {
        this.commands = commands;
        reset();
    }

    public void buffer(int binding, long buffer, long offset, int stride) {
        buffers[binding] = buffer;
        offsets[binding] = offset;
        strides[binding] = stride;
    }

    public void bind(@Nullable VertexInputLayout layout) {
        final VkCommandBuffer cmd = commands.cmd();
        if (generation != commands.generation()) {
            generation = commands.generation();
            reset();
        }
        if (layout == null || layout.bindings().isEmpty()) {
            reset();
            return;
        }
        final List<Binding> bindings = layout.bindings();
        int changed = 0;
        for (int k = 0, n = bindings.size(); k < n; k++) {
            final int i = bindings.get(k).binding();
            if (buffers[i] == boundBuffers[i] && offsets[i] == boundOffsets[i] && strides[i] == boundStrides[i]) continue;
            changed |= 1 << i;
        }
        if (changed != 0) bindBuffers(cmd, changed);
    }

    private void bindBuffers(VkCommandBuffer cmd, int changed) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long pBuffers = stack.nmalloc(Long.BYTES, BINDINGS * Long.BYTES);
            final long pOffsets = stack.nmalloc(Long.BYTES, BINDINGS * Long.BYTES);
            final long pStrides = stack.nmalloc(Long.BYTES, BINDINGS * Long.BYTES);
            for (int rest = changed; rest != 0; ) {
                final int first = Integer.numberOfTrailingZeros(rest);
                final int count = Integer.numberOfTrailingZeros(~(rest >>> first));
                for (int k = 0; k < count; k++) {
                    final int i = first + k;
                    MemoryUtil.memPutLong(pBuffers + (long) k * Long.BYTES, buffers[i]);
                    MemoryUtil.memPutLong(pOffsets + (long) k * Long.BYTES, offsets[i]);
                    MemoryUtil.memPutLong(pStrides + (long) k * Long.BYTES, strides[i]);
                    boundBuffers[i] = buffers[i];
                    boundOffsets[i] = offsets[i];
                    boundStrides[i] = strides[i];
                }
                VK13.nvkCmdBindVertexBuffers2(cmd, first, count, pBuffers, pOffsets, MemoryUtil.NULL, pStrides);
                rest &= -1 << first + count;
            }
        }
    }

    public void reset() {
        Arrays.fill(boundBuffers, UNKNOWN);
        Arrays.fill(boundStrides, UNKNOWN);
    }
}
