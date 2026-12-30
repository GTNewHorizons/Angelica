package com.gtnewhorizons.angelica.vulkan.query;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

import java.nio.LongBuffer;
import java.util.concurrent.atomic.AtomicInteger;

final class VulkanQueryBackend implements QueryBackend {

    // MoltenVK has GPU timestamps for only 32 query pools, any further pool gets CPU time
    private static final int MOLTENVK_TIME_POOLS = 32;
    private static final AtomicInteger TIME_POOLS = new AtomicInteger();

    private final Recorder recorder;
    private final VkDevice device;
    private final Recorders recorders;
    private final boolean timesOnlyPasses;
    // llvmpipe takes a timestamp only when its current batch ends, and a barrier ends the batch
    private final boolean batchesTimestamps;
    private final boolean isMoltenVk;
    private @Nullable Allocations.Buffer filled;

    VulkanQueryBackend(Recorder recorder, Recorders recorders, VulkanDevice device) {
        this.recorder = recorder;
        this.recorders = recorders;
        this.device = device.handle();
        final int driver = device.caps().device().driverId();
        this.batchesTimestamps = driver == VK12.VK_DRIVER_ID_MESA_LLVMPIPE;
        this.isMoltenVk = driver == VK12.VK_DRIVER_ID_MOLTENVK;
        this.timesOnlyPasses = driver == VK12.VK_DRIVER_ID_MESA_KOSMICKRISP || batchesTimestamps || isMoltenVk;
    }

    @Override
    public long createPool(int type) {
        final boolean counted = type == TIMESTAMP && isMoltenVk;
        if (counted && TIME_POOLS.incrementAndGet() > MOLTENVK_TIME_POOLS) {
            TIME_POOLS.decrementAndGet();
            throw new VulkanException("vkCreateQueryPool", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        }
        boolean created = false;
        try {
            final long pool = create(type);
            created = true;
            return pool;
        } finally {
            if (counted && !created) TIME_POOLS.decrementAndGet();
        }
    }

    private long create(int type) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkQueryPoolCreateInfo info = VkQueryPoolCreateInfo.calloc(stack).sType$Default().queryCount(Chunk.SIZE).queryType(type == OCCLUSION ? VK10.VK_QUERY_TYPE_OCCLUSION : VK10.VK_QUERY_TYPE_TIMESTAMP);
            final LongBuffer pool = stack.mallocLong(1);
            Vk.check(VK10.vkCreateQueryPool(device, info, null, pool), "vkCreateQueryPool");
            return pool.get(0);
        }
    }

    @Override
    public void destroyPool(int type, long pool) {
        VK10.vkDestroyQueryPool(device, pool, null);
        if (type == TIMESTAMP && isMoltenVk) TIME_POOLS.decrementAndGet();
    }

    @Override
    public void reset(long pool) {
        VK12.vkResetQueryPool(device, pool, 0, Chunk.SIZE);
    }

    @Override
    public boolean scopeOpen() {
        return recorder.commands().isRendering();
    }

    @Override
    public long recordingEpoch() {
        return recorder.epochs().begin();
    }

    @Override
    public void begin(long pool, int index, boolean precise) {
        VK10.vkCmdBeginQuery(recorder.commands().cmd(), pool, index, precise ? VK10.VK_QUERY_CONTROL_PRECISE_BIT : 0);
    }

    @Override
    public void end(long pool, int index) {
        VK10.vkCmdEndQuery(recorder.commands().cmd(), pool, index);
    }

    @Override
    public void writeTimestamp(long pool, int index) {
        recorder.commands().recordPendingClear();
        final VkCommandBuffer cmd = timesOnlyPasses ? recorder.commands().outsideRendering() : recorder.commands().cmd();
        writeTimestamp(cmd, pool, index);
    }

    private void writeTimestamp(VkCommandBuffer cmd, long pool, int index) {
        VK13.vkCmdWriteTimestamp2(cmd, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, index);
        if (batchesTimestamps) BarrierBatch.executionOnly(cmd);
        if (isMoltenVk) holdWhatFollows(cmd);
    }

    // MoltenVK writes timestamps where no barrier can wait for them
    private void holdWhatFollows(VkCommandBuffer cmd) {
        if (filled == null) filled = recorders.acquireReadback(Integer.BYTES);
        BarrierBatch.beforeCopies(cmd);
        VK10.vkCmdFillBuffer(cmd, filled.handle(), 0L, Integer.BYTES, 0);
        BarrierBatch.executionOnly(cmd);
    }

    @Override
    public void destroy() {
        if (filled != null) recorders.releaseReadback(filled);
        filled = null;
    }

    @Override
    public boolean timesOnlyPasses() {
        return timesOnlyPasses;
    }

    @Override
    public void writeTimeBetweenPasses(long pool, int index) {
        writeTimestamp(recorder.commands().cmd(), pool, index);
    }

    @Override
    public int workRecorded() {
        return recorder.workRecorded();
    }

    @Override
    public void read(long pool, int first, int count, long[] out) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer data = stack.mallocLong(2 * count);
            final int result = VK10.vkGetQueryPoolResults(device, pool, first, count, data, 2L * Long.BYTES, VK10.VK_QUERY_RESULT_64_BIT | VK10.VK_QUERY_RESULT_WITH_AVAILABILITY_BIT);
            if (result != VK10.VK_NOT_READY) Vk.check(result, "vkGetQueryPoolResults");
            data.get(0, out, 0, 2 * count);
        }
    }

    @Override
    public long submittedPoint(long epoch) {
        return recorder.epochs().openEpoch() == epoch ? 0L : recorder.lastSubmitted();
    }

    @Override
    public boolean isComplete(long point) {
        return recorders.timeline().isComplete(point);
    }

    @Override
    public void waitFor(long point) {
        recorders.waitFor(point);
    }

    @Override
    public void flush() {
        recorders.flush(recorder, "query result");
    }

    @Override
    public void requestFlush() {
        recorder.requestFlush();
    }

    @Override
    public void serveRequests() {
        recorder.serveRequests();
    }
}
