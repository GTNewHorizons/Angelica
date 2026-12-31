package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.CommandBufferLayouts;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;

public final class UploadEncoder implements Commands {

    private static final int READ = 1;
    private static final int WRITE = 2;

    private final CommandPools pools;
    private final RecordingUses uses;
    private final CommandBufferLayouts layouts = new CommandBufferLayouts();
    private final BarrierBatch barriers = new BarrierBatch();
    private final Reference2IntOpenHashMap<TrackedVersion> sinceBarrier = new Reference2IntOpenHashMap<>();
    private VkCommandBuffer cmd;
    private boolean followsEarlierSubmits;

    UploadEncoder(CommandPools pools, RecordingUses uses) {
        this.pools = pools;
        this.uses = uses;
    }

    @Override
    public VkCommandBuffer cmd() {
        if (cmd == null) throw new IllegalStateException("the encoder has not begun");
        return cmd;
    }

    @Override
    public void require(TrackedImage image, SubresourceRange range, ImageUse use) {
        layouts.require(image, range, use, barriers);
    }

    @Override
    public void discard(TrackedImage image, SubresourceRange range, ImageUse use) {
        layouts.discard(image, range, use, barriers);
    }

    @Override
    public void flushBarriers() {
        barriers.flush(cmd());
    }

    public @Nullable Commands begin(@Nullable TrackedVersion read, TrackedVersion write, boolean afterEarlierSubmits) {
        return begin(read, write, false, afterEarlierSubmits);
    }

    public @Nullable Commands beginImageWrite(@Nullable TrackedVersion read, TrackedVersion image) {
        return begin(read, image, true, false);
    }

    private @Nullable Commands begin(@Nullable TrackedVersion read, TrackedVersion write, boolean writeOrdered, boolean afterEarlierSubmits) {
        if (read != null && !uses.markInUploads(read, false)) return null;
        if (!uses.markInUploads(write, true)) return null;
        if (cmd == null) cmd = pools.begin();
        add(read, write, writeOrdered, afterEarlierSubmits);
        return this;
    }

    private void add(@Nullable TrackedVersion read, TrackedVersion write, boolean writeOrdered, boolean afterEarlierSubmits) {
        if (afterEarlierSubmits && !followsEarlierSubmits) {
            BarrierBatch.beforeCopies(cmd);
            followsEarlierSubmits = true;
            sinceBarrier.clear();
        } else if (read != null && (sinceBarrier.getInt(read) & WRITE) != 0 || !writeOrdered && sinceBarrier.getInt(write) != 0) {
            BarrierBatch.betweenCopies(cmd);
            sinceBarrier.clear();
        }
        if (read != null) sinceBarrier.put(read, sinceBarrier.getInt(read) | READ);
        if (!writeOrdered) sinceBarrier.put(write, sinceBarrier.getInt(write) | WRITE);
    }

    void end(SubmitBatch batch) {
        if (cmd == null) return;
        layouts.settle(ImageUse.SAMPLED, barriers);
        barriers.addAfterCopies();
        flushBarriers();
        Vk.check(VK10.vkEndCommandBuffer(cmd), "vkEndCommandBuffer(upload prologue)");
        batch.setUploads(cmd, layouts);
        reset();
    }

    private void reset() {
        cmd = null;
        followsEarlierSubmits = false;
        sinceBarrier.clear();
    }

    void abandon() {
        layouts.clear();
        barriers.clear();
        reset();
    }
}
