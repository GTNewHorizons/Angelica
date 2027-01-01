package com.gtnewhorizons.angelica.vulkan.sync;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkMemoryBarrier2;

import java.util.Arrays;

@Accessors(fluent = true)
public final class BarrierBatch {

    private static final long AFTER_COPY_STAGES = VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK13.VK_PIPELINE_STAGE_2_HOST_BIT;
    private static final long AFTER_COPY_ACCESS = VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT | VK13.VK_ACCESS_2_INDEX_READ_BIT | VK13.VK_ACCESS_2_UNIFORM_READ_BIT
        | VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT
        | VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT | VK13.VK_ACCESS_2_HOST_READ_BIT;
    private static final long TRANSFER_ACCESS = VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;

    private static final int MAX_BARRIERS_ON_STACK = 128;

    private ImageBarrier[] barriers = new ImageBarrier[0];
    private int size;
    private int[] groupStarts = new int[4];
    private int groupCount;
    @Getter private long memorySrcStages;
    private long memorySrcAccess;
    private long memoryDstStages;
    private long memoryDstAccess;

    public void addMemory(long srcStages, long srcAccess, long dstStages, long dstAccess) {
        memorySrcStages |= srcStages;
        memorySrcAccess |= srcAccess;
        memoryDstStages |= dstStages;
        memoryDstAccess |= dstAccess;
    }

    public void addFull() {
        addMemory(VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK13.VK_ACCESS_2_MEMORY_WRITE_BIT, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK13.VK_PIPELINE_STAGE_2_HOST_BIT,
            VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT | VK13.VK_ACCESS_2_HOST_READ_BIT);
    }

    public void addAfterCopies() {
        addMemory(VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT, AFTER_COPY_STAGES, AFTER_COPY_ACCESS);
    }

    public void add(TrackedImage image, SubresourceRange range, ImageUse from, ImageUse to) {
        add(image, range.baseLevel(), range.levelCount(), range.baseLayer(), range.layerCount(), from, to);
    }

    public void add(TrackedImage image, int baseLevel, int levelCount, int baseLayer, int layerCount, ImageUse from, ImageUse to) {
        if (groupCount == 0) startGroup();
        for (int i = groupStarts[groupCount - 1]; i < size; i++) {
            final ImageBarrier pending = barriers[i];
            if (!pending.overlaps(image, baseLevel, levelCount, baseLayer, layerCount)) continue;
            if (pending.sameRange(baseLevel, levelCount, baseLayer, layerCount)) {
                pending.retarget(to);
                return;
            }
            startGroup();
            break;
        }
        if (size == barriers.length) grow();
        barriers[size++].set(image, baseLevel, levelCount, baseLayer, layerCount, from, to);
    }

    private void startGroup() {
        if (groupCount == groupStarts.length) groupStarts = Arrays.copyOf(groupStarts, groupCount * 2);
        groupStarts[groupCount++] = size;
    }

    private void grow() {
        barriers = Arrays.copyOf(barriers, Math.max(8, size * 2));
        for (int i = size; i < barriers.length; i++) {
            barriers[i] = new ImageBarrier();
        }
    }

    public boolean isEmpty() {
        return size == 0 && memorySrcStages == 0L;
    }

    public void flush(VkCommandBuffer cmd) {
        if (isEmpty()) return;
        final boolean memory = memorySrcStages != 0L;
        if (size == 0) record(cmd, 0, 0, true);
        for (int g = 0; g < groupCount; g++) {
            final int end = g + 1 < groupCount ? groupStarts[g + 1] : size;
            for (int i = groupStarts[g]; i < end; i += MAX_BARRIERS_ON_STACK) {
                record(cmd, i, Math.min(end, i + MAX_BARRIERS_ON_STACK), memory && i == 0);
            }
        }
        clear();
    }

    private void record(VkCommandBuffer cmd, int start, int end, boolean memory) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long info = info(stack);
            if (end > start) {
                final long images = stack.ncalloc(VkImageMemoryBarrier2.ALIGNOF, end - start, VkImageMemoryBarrier2.SIZEOF);
                for (int i = start; i < end; i++) {
                    barriers[i].fill(images + (long) (i - start) * VkImageMemoryBarrier2.SIZEOF);
                }
                VkDependencyInfo.nimageMemoryBarrierCount(info, end - start);
                MemoryUtil.memPutAddress(info + VkDependencyInfo.PIMAGEMEMORYBARRIERS, images);
            }
            if (memory) addMemory(stack, info, memorySrcStages, memorySrcAccess, memoryDstStages, memoryDstAccess);
            VK13.nvkCmdPipelineBarrier2(cmd, info);
        }
    }

    private static long info(MemoryStack stack) {
        final long info = stack.ncalloc(VkDependencyInfo.ALIGNOF, 1, VkDependencyInfo.SIZEOF);
        VkDependencyInfo.nsType(info, VK13.VK_STRUCTURE_TYPE_DEPENDENCY_INFO);
        return info;
    }

    private static void addMemory(MemoryStack stack, long info, long srcStages, long srcAccess, long dstStages, long dstAccess) {
        final long memory = stack.ncalloc(VkMemoryBarrier2.ALIGNOF, 1, VkMemoryBarrier2.SIZEOF);
        VkMemoryBarrier2.nsType(memory, VK13.VK_STRUCTURE_TYPE_MEMORY_BARRIER_2);
        VkMemoryBarrier2.nsrcStageMask(memory, srcStages);
        VkMemoryBarrier2.nsrcAccessMask(memory, srcAccess);
        VkMemoryBarrier2.ndstStageMask(memory, dstStages);
        VkMemoryBarrier2.ndstAccessMask(memory, dstAccess);
        VkDependencyInfo.nmemoryBarrierCount(info, 1);
        MemoryUtil.memPutAddress(info + VkDependencyInfo.PMEMORYBARRIERS, memory);
    }

    private static void recordMemory(VkCommandBuffer cmd, long srcStages, long srcAccess, long dstStages, long dstAccess) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long info = info(stack);
            addMemory(stack, info, srcStages, srcAccess, dstStages, dstAccess);
            VK13.nvkCmdPipelineBarrier2(cmd, info);
        }
    }

    public static void executionOnly(VkCommandBuffer cmd) {
        recordMemory(cmd, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0L, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0L);
    }

    public static void beforeCopies(VkCommandBuffer cmd) {
        recordMemory(cmd, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK13.VK_ACCESS_2_MEMORY_WRITE_BIT, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, TRANSFER_ACCESS);
    }

    public static void betweenCopies(VkCommandBuffer cmd) {
        recordMemory(cmd, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, TRANSFER_ACCESS);
    }

    public static void afterCopies(VkCommandBuffer cmd) {
        recordMemory(cmd, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT, AFTER_COPY_STAGES, AFTER_COPY_ACCESS);
    }

    public void clear() {
        for (int i = 0; i < size; i++) {
            barriers[i].release();
        }
        size = 0;
        groupCount = 0;
        memorySrcStages = 0L;
        memorySrcAccess = 0L;
        memoryDstStages = 0L;
        memoryDstAccess = 0L;
    }
}
