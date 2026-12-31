package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues.Group;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;

import java.util.Arrays;

public final class DynamicStateApplier {

    private static final int WORDS = DynamicValues.WORDS;

    private final CommandRecorder commands;
    private final long[] applied = new long[WORDS];
    private long generation;
    private DynamicValues last;
    private int lastRevision;

    public DynamicStateApplier(CommandRecorder commands) {
        this.commands = commands;
        reset();
    }

    private void reset() {
        Arrays.fill(applied, DynamicValues.UNSET);
        last = null;
    }

    public void apply(DynamicValues values) {
        final VkCommandBuffer cmd = commands.cmd();
        if (generation != commands.generation()) {
            generation = commands.generation();
            reset();
        }
        if (values == last && values.revision == lastRevision) return;
        last = null;
        final long[] words = values.words;
        int differs = Arrays.mismatch(applied, words);
        int from = 0;
        while (differs >= 0) {
            final Group g = DynamicValues.GROUP_OF_WORD[from + differs];
            record(cmd, g, values);
            System.arraycopy(words, g.offset, applied, g.offset, g.length);
            from = g.offset + g.length;
            differs = Arrays.mismatch(applied, from, WORDS, words, from, WORDS);
        }
        last = values;
        lastRevision = values.revision;
    }

    private void record(VkCommandBuffer cmd, Group g, DynamicValues v) {
        final int first = v.value(g, 0);
        switch (g) {
            case VIEWPORT -> viewport(cmd, v);
            case SCISSOR -> scissor(cmd, v);
            case LINE_WIDTH -> VK10.vkCmdSetLineWidth(cmd, v.floatValue(g, 0));
            case DEPTH_BIAS -> VK10.vkCmdSetDepthBias(cmd, v.floatValue(g, 0), v.floatValue(g, 1), v.floatValue(g, 2));
            case DEPTH_BIAS_ENABLE -> VK13.vkCmdSetDepthBiasEnable(cmd, first != VK10.VK_FALSE);
            case BLEND_CONSTANTS -> blendConstants(cmd, v);
            case STENCIL_COMPARE_MASK, STENCIL_WRITE_MASK, STENCIL_REFERENCE -> {
                final int back = v.value(g, 1);
                stencilValue(cmd, g, frontFaces(first == back), first);
                if (first != back) stencilValue(cmd, g, VK10.VK_STENCIL_FACE_BACK_BIT, back);
            }
            case STENCIL_TEST -> VK13.vkCmdSetStencilTestEnable(cmd, first != VK10.VK_FALSE);
            case STENCIL_OP -> {
                final boolean same = Arrays.equals(v.words, g.offset, g.offset + 4, v.words, g.offset + 4, g.offset + 8);
                VK13.vkCmdSetStencilOp(cmd, frontFaces(same), first, v.value(g, 1), v.value(g, 2), v.value(g, 3));
                if (!same) VK13.vkCmdSetStencilOp(cmd, VK10.VK_STENCIL_FACE_BACK_BIT, v.value(g, 4), v.value(g, 5), v.value(g, 6), v.value(g, 7));
            }
            case CULL_MODE -> VK13.vkCmdSetCullMode(cmd, first);
            case FRONT_FACE -> VK13.vkCmdSetFrontFace(cmd, first);
            case TOPOLOGY -> VK13.vkCmdSetPrimitiveTopology(cmd, first);
            case DEPTH_TEST -> VK13.vkCmdSetDepthTestEnable(cmd, first != VK10.VK_FALSE);
            case DEPTH_WRITE -> VK13.vkCmdSetDepthWriteEnable(cmd, first != VK10.VK_FALSE);
            case DEPTH_COMPARE -> VK13.vkCmdSetDepthCompareOp(cmd, first);
            case RASTERIZER_DISCARD -> VK13.vkCmdSetRasterizerDiscardEnable(cmd, first != VK10.VK_FALSE);
            case PRIMITIVE_RESTART -> VK13.vkCmdSetPrimitiveRestartEnable(cmd, first != VK10.VK_FALSE);
        }
    }

    private static int frontFaces(boolean both) {
        return both ? VK10.VK_STENCIL_FACE_FRONT_AND_BACK : VK10.VK_STENCIL_FACE_FRONT_BIT;
    }

    private static void stencilValue(VkCommandBuffer cmd, Group g, int faces, int value) {
        switch (g) {
            case STENCIL_COMPARE_MASK -> VK10.vkCmdSetStencilCompareMask(cmd, faces, value);
            case STENCIL_WRITE_MASK -> VK10.vkCmdSetStencilWriteMask(cmd, faces, value);
            case STENCIL_REFERENCE -> VK10.vkCmdSetStencilReference(cmd, faces, value);
            default -> throw new IllegalArgumentException(g.name());
        }
    }

    private static void viewport(VkCommandBuffer cmd, DynamicValues v) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long viewport = stack.nmalloc(VkViewport.ALIGNOF, VkViewport.SIZEOF);
            for (int i = 0; i < DynamicValues.VIEWPORT_VALUES; i++) {
                MemoryUtil.memPutInt(viewport + (long) i * Integer.BYTES, v.value(Group.VIEWPORT, i));
            }
            VK13.nvkCmdSetViewportWithCount(cmd, 1, viewport);
        }
    }

    private static void scissor(VkCommandBuffer cmd, DynamicValues v) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long rect = stack.nmalloc(VkRect2D.ALIGNOF, VkRect2D.SIZEOF);
            for (int i = 0; i < DynamicValues.SCISSOR_VALUES; i++) {
                MemoryUtil.memPutInt(rect + (long) i * Integer.BYTES, v.value(Group.SCISSOR, i));
            }
            VK13.nvkCmdSetScissorWithCount(cmd, 1, rect);
        }
    }

    private static void blendConstants(VkCommandBuffer cmd, DynamicValues v) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long constants = stack.nmalloc(Float.BYTES, 4 * Float.BYTES);
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutFloat(constants + (long) i * Float.BYTES, v.floatValue(Group.BLEND_CONSTANTS, i));
            }
            VK10.nvkCmdSetBlendConstants(cmd, constants);
        }
    }
}
