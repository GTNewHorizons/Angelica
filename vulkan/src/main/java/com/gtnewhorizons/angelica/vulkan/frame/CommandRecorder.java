package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.CommandBufferLayouts;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.util.function.LongConsumer;

@Accessors(fluent = true)
public final class CommandRecorder implements Commands {

    public interface Rendering {
        void end();
    }

    public interface PendingClear {
        boolean covers(TrackedImage image);

        boolean record(@Nullable TrackedImage image);
    }

    public interface Groups {
        void began(VkCommandBuffer cmd);

        void ending();

        void abandoned();
    }

    @Getter(AccessLevel.PACKAGE) private final CommandPools pools;
    private final RecordingEpochs epochs;
    @Getter private final RecorderCounters counters;
    private final SubmitBatch batch;
    private final CommandBufferLayouts layouts = new CommandBufferLayouts();
    private final BarrierBatch barriers = new BarrierBatch();
    @Getter private final ResourceAccessTracker storage = new ResourceAccessTracker(barriers);

    private VkCommandBuffer current;
    private Rendering rendering;
    private @Nullable PendingClear pendingClear;
    private @Nullable Groups groups;
    @Getter private long generation;
    private boolean foreign;

    CommandRecorder(CommandPools pools, RecordingEpochs epochs, RecorderCounters counters, SubmitBatch batch) {
        this.pools = pools;
        this.epochs = epochs;
        this.counters = counters;
        this.batch = batch;
    }

    @Override
    public VkCommandBuffer cmd() {
        if (current == null) begin();
        return current;
    }

    private void begin() {
        rejectInsideForeign();
        epochs.begin();
        current = pools.begin();
        generation++;
        if (groups != null) groups.began(current);
    }

    public void foreign(LongConsumer commands) {
        barriers.addFull();
        final VkCommandBuffer cmd = outsideRendering();
        current = null;
        foreign = true;
        try {
            commands.accept(cmd.address());
        } finally {
            foreign = false;
            current = cmd;
            generation++;
            barriers.addFull();
        }
    }

    void rejectInsideForeign() {
        if (foreign) throw new IllegalStateException("a GL call or another record() inside of the commands a mod records");
    }

    public void groups(Groups g) {
        rejectInsideForeign();
        groups = g;
        if (current != null) g.began(current);
    }

    public VkCommandBuffer outsideRendering() {
        endRendering();
        cmd();
        flushBarriers();
        return current;
    }

    public void renderingBegan(Rendering open) {
        if (rendering != null) throw new IllegalStateException("rendering began twice");
        rendering = open;
    }

    public void pendingClear(@Nullable PendingClear clear) {
        if (clear != null) {
            if (rendering != null) throw new IllegalStateException("a clear cannot wait while rendering");
            cmd();
        }
        pendingClear = clear;
    }

    public boolean hasPendingClear() {
        return pendingClear != null;
    }

    public void recordPendingClear() {
        if (pendingClear != null) record(null);
    }

    public void recordPendingClear(TrackedImage image) {
        if (pendingClear != null && pendingClear.covers(image)) record(image);
    }

    private void record(@Nullable TrackedImage image) {
        endRendering();
        final PendingClear clear = pendingClear;
        pendingClear = null;
        if (!clear.record(image)) pendingClear = clear;
    }

    public void renderingEnded() {
        rendering = null;
    }

    public boolean isRendering() {
        return rendering != null;
    }

    private void endRendering() {
        if (rendering == null) return;
        rendering.end();
        if (rendering != null) throw new IllegalStateException("rendering is still open after end()");
    }

    public void require(TrackedImage image, ImageUse use) {
        require(image, image.whole(), use);
    }

    @Override
    public void require(TrackedImage image, SubresourceRange range, ImageUse use) {
        recordPendingClear(image);
        endRendering();
        cmd();
        layouts.require(image, range, use, barriers);
    }

    @Override
    public void discard(TrackedImage image, SubresourceRange range, ImageUse use) {
        recordPendingClear(image);
        endRendering();
        cmd();
        layouts.discard(image, range, use, barriers);
    }

    @Override
    public void flushBarriers() {
        if (current == null || barriers.isEmpty()) return;
        endRendering();
        barriers.flush(current);
    }

    public void flushBeforeRendering() {
        cmd();
        storage.beforeScopeBegin();
        flushBarriers();
    }

    public CommandBufferLayouts.Entry layout(TrackedImage image) {
        cmd();
        return layouts.entry(image);
    }

    public void track(CommandBufferLayouts.Entry image, SubresourceRange range, ImageUse use) {
        recordPendingClear(image.image());
        layouts.require(image, range, use, barriers);
        if (!barriers.isEmpty()) throw new IllegalStateException("using " + image.image() + " as " + use + " while rendering needs a barrier");
    }

    public void imageUsed(CommandBufferLayouts.Entry image, SubresourceRange range, boolean write, long scope) {
        storage.imageUsed(image.image(), write, scope);
        image.usedInScope(range, scope);
    }

    void end() {
        if (current == null) return;
        endRendering();
        recordPendingClear();
        storage.endCommandBuffer();
        flushBarriers();
        if (groups != null) groups.ending();
        Vk.check(VK10.vkEndCommandBuffer(current), "vkEndCommandBuffer");
        batch.setCommands(current, layouts);
        current = null;
    }

    void abandon() {
        if (current == null) return;
        if (groups != null) groups.abandoned();
        current = null;
        layouts.clear();
        rendering = null;
        pendingClear = null;
        storage.reset();
        barriers.clear();
    }

    void roll(int slot) {
        pools.roll(slot);
    }

    void destroy() {
        pools.destroy();
    }
}
