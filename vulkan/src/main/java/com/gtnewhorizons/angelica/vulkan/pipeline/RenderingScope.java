package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingUses;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkClearAttachment;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkClearRect;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;

@Accessors(fluent = true)
public final class RenderingScope implements CommandRecorder.Rendering, CommandRecorder.PendingClear {

    public static final int COLOR_FEEDBACK = 1;
    public static final int DEPTH_READ_ONLY = 1 << PipelineState.MAX_SLOTS;
    public static final int DEPTH_FEEDBACK = DEPTH_READ_ONLY << 1;

    private static final int EVERY_ATTACHMENT = ~0;

    private static final ImageUse COLOR_READ = ImageUse.of(ImageUse.COLOR_ATTACHMENT.layout(), ImageUse.COLOR_ATTACHMENT.stages(), VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT);
    private static final ImageUse DEPTH_STENCIL_READ = ImageUse.of(ImageUse.DEPTH_STENCIL_ATTACHMENT.layout(), ImageUse.DEPTH_STENCIL_ATTACHMENT.stages(), VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT);

    private final CommandRecorder commands;
    private final RecordingUses uses;
    private final ScopeListener listener;

    private @Nullable RenderTargets targets;
    private int requirements;
    @Getter private long generation;

    private final WaitingClears waiting = new WaitingClears();
    private final WaitingClears.Group taken = new WaitingClears.Group();

    public RenderingScope(CommandRecorder commands, RecordingUses uses, ScopeListener listener) {
        this.commands = commands;
        this.uses = uses;
        this.listener = listener;
    }

    public boolean isOpen() {
        return commands.isRendering();
    }

    public boolean accepts(RenderTargets wanted, int required) {
        return isOpen() && wanted == targets && required == requirements && !(commands.storage().hasPendingWrites() && framebufferBarrierAfterStore());
    }

    public boolean ensureOpen(RenderTargets wanted, int required) {
        if (accepts(wanted, required)) return true;
        end();
        return begin(wanted, required);
    }

    public ClearPlan.Result clear(ClearPlan plan) {
        final int cleared = plan.clears();
        if (cleared != 0 && !clear(plan, cleared)) return ClearPlan.Result.TARGETS_REPLACED;
        return plan.needsDraw() ? ClearPlan.Result.NEEDS_DRAW : ClearPlan.Result.DONE;
    }

    private boolean clear(ClearPlan plan, int cleared) {
        final RenderTargets t = plan.targets();
        final boolean inScope = accepts(t, requirements) && !readsWhatIsCleared(cleared, requirements);
        if (!inScope) {
            end();
            if (plan.foldable()) return keepPending(plan, t, cleared);
            if (!begin(t, 0)) return false;
        }
        clearAttachments(plan, t, cleared);
        return true;
    }

    private static boolean readsWhatIsCleared(int cleared, int required) {
        return (cleared & required & ~ClearPlan.DEPTH_STENCIL) != 0 || (cleared & ClearPlan.DEPTH_STENCIL) != 0 && (required & (DEPTH_READ_ONLY | DEPTH_FEEDBACK)) != 0;
    }

    private boolean keepPending(ClearPlan plan, RenderTargets t, int cleared) {
        recordClearsBefore(t, 0);
        final int slots = t.formats.colorCount();
        final Attachment depthStencil = t.depthStencil();
        for (int i = 0; i < slots; i++) {
            if ((cleared & 1 << i) != 0 && !mark(t.color(i), true)) return false;
        }
        if ((cleared & ClearPlan.DEPTH_STENCIL) != 0 && !mark(depthStencil, true)) return false;

        final int before = take(t);
        for (int i = 0; i < slots; i++) {
            if ((cleared & 1 << i) == 0) continue;
            if ((before & 1 << i) == 0) require(t.color(i), ImageUse.COLOR_ATTACHMENT);
            taken.color(i, plan.colors, i);
        }
        if ((cleared & ClearPlan.DEPTH_STENCIL) != 0 && (before & ClearPlan.DEPTH_STENCIL) == 0) require(depthStencil, ImageUse.DEPTH_STENCIL_ATTACHMENT);
        if ((cleared & ClearPlan.DEPTH) != 0) taken.depth = plan.depth();
        if ((cleared & ClearPlan.STENCIL) != 0) taken.stencil = plan.stencil();
        taken.clears = before | cleared;
        taken.keepLast(t, cleared);
        if (waiting.isFull()) commands.recordPendingClear(waiting.oldest());
        waiting.add(t, taken);
        commands.pendingClear(this);
        return true;
    }

    private void recordClearsBefore(RenderTargets t, int required) {
        if (!commands.hasPendingClear()) {
            waiting.clear();
            return;
        }
        TrackedImage image;
        while ((image = waiting.imageToClearBefore(t, required)) != null) {
            commands.recordPendingClear(image);
        }
    }

    private int take(RenderTargets t) {
        waiting.take(t, taken);
        if (waiting.isEmpty()) commands.pendingClear(null);
        return taken.clears;
    }

    public void forgetClears(RenderTargets t) {
        if (commands.hasPendingClear()) take(t);
    }

    @Override
    public boolean covers(TrackedImage image) {
        return waiting.covers(image);
    }

    @Override
    public boolean record(@Nullable TrackedImage image) {
        commands.flushBarriers();
        final VkCommandBuffer cmd = commands.cmd();
        for (int i = 0; i < waiting.size(); ) {
            final WaitingClears.Group group = waiting.get(i);
            if (image != null && !group.covers(image)) {
                i++;
                continue;
            }
            beginRendering(cmd, group.targets, 0, group.clears, group);
            VK13.vkCmdEndRendering(cmd);
            waiting.remove(i);
            listener.clearPassRecorded();
        }
        return waiting.isEmpty();
    }

    private void clearAttachments(ClearPlan plan, RenderTargets t, int cleared) {
        final int colorCount = Integer.bitCount(cleared & ~ClearPlan.DEPTH_STENCIL);
        final int count = colorCount + ((cleared & ClearPlan.DEPTH_STENCIL) != 0 ? 1 : 0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long attachments = stack.ncalloc(VkClearAttachment.ALIGNOF, count, VkClearAttachment.SIZEOF);
            long a = attachments;
            for (int left = cleared & ~ClearPlan.DEPTH_STENCIL; left != 0; left &= left - 1, a += VkClearAttachment.SIZEOF) {
                final int slot = Integer.numberOfTrailingZeros(left);
                VkClearAttachment.naspectMask(a, VK10.VK_IMAGE_ASPECT_COLOR_BIT);
                VkClearAttachment.ncolorAttachment(a, slot);
                putColor(a + VkClearAttachment.CLEARVALUE, plan.colors, slot);
            }
            if (count != colorCount) {
                VkClearAttachment.naspectMask(a, ((cleared & ClearPlan.DEPTH) != 0 ? VK10.VK_IMAGE_ASPECT_DEPTH_BIT : 0) | ((cleared & ClearPlan.STENCIL) != 0 ? VK10.VK_IMAGE_ASPECT_STENCIL_BIT : 0));
                VkClearDepthStencilValue.ndepth(a + VkClearAttachment.CLEARVALUE, plan.depth());
                VkClearDepthStencilValue.nstencil(a + VkClearAttachment.CLEARVALUE, plan.stencil());
            }
            final long rect = stack.ncalloc(VkClearRect.ALIGNOF, 1, VkClearRect.SIZEOF);
            area(rect + VkClearRect.RECT, plan.x(), plan.y(), plan.width(), plan.height());
            VkClearRect.nlayerCount(rect, 1);
            VK10.nvkCmdClearAttachments(commands.cmd(), count, attachments, 1, rect);
        }
    }

    private static void putColor(long address, int[] colors, int slot) {
        for (int i = 0; i < 4; i++) {
            MemoryUtil.memPutInt(address + (long) i * Integer.BYTES, colors[slot * 4 + i]);
        }
    }

    private boolean framebufferBarrierAfterStore() {
        final ResourceAccessTracker storage = commands.storage();
        for (int i = 0, slots = targets.formats.colorCount(); i < slots; i++) {
            final Attachment color = targets.color(i);
            if (color != null && storage.explicitlyOrdered(color.image(), COLOR_READ, generation)) return true;
        }
        final Attachment depthStencil = targets.depthStencil();
        return depthStencil != null && storage.explicitlyOrdered(depthStencil.image(), DEPTH_STENCIL_READ, generation);
    }

    private static ImageUse colorUse(int slot, int required) {
        return (required & COLOR_FEEDBACK << slot) != 0 ? ImageUse.COLOR_ATTACHMENT_FEEDBACK : ImageUse.COLOR_ATTACHMENT;
    }

    private static ImageUse depthStencilUse(int required) {
        if ((required & DEPTH_FEEDBACK) != 0) return ImageUse.DEPTH_STENCIL_FEEDBACK;
        return (required & DEPTH_READ_ONLY) != 0 ? ImageUse.DEPTH_STENCIL_READ_ONLY : ImageUse.DEPTH_STENCIL_ATTACHMENT;
    }

    private boolean begin(RenderTargets t, int required) {
        final VkCommandBuffer cmd = commands.cmd();
        recordClearsBefore(t, required);

        final int slots = t.formats.colorCount();
        final Attachment depthStencil = t.depthStencil();
        final ImageUse depthStencilUse = depthStencilUse(required);
        for (int i = 0; i < slots; i++) {
            if (!mark(t.color(i), true)) return false;
        }
        if (!mark(depthStencil, depthStencilUse.writes())) return false;

        final int cleared = take(t);
        for (int i = 0; i < slots; i++) {
            if ((cleared & 1 << i) == 0) require(t.color(i), colorUse(i, required));
        }
        if ((cleared & ClearPlan.DEPTH_STENCIL) == 0) require(depthStencil, depthStencilUse);
        commands.flushBeforeRendering();

        beginRendering(cmd, t, required, EVERY_ATTACHMENT, taken);
        targets = t;
        requirements = required;
        generation++;
        commands.renderingBegan(this);
        for (int i = 0; i < slots; i++) {
            used(t.color(i));
        }
        used(depthStencil);
        boolean begun = false;
        try {
            listener.scopeBegun();
            begun = true;
        } finally {
            if (!begun) end();
        }
        return true;
    }

    private void beginRendering(VkCommandBuffer cmd, RenderTargets t, int required, int attached, WaitingClears.Group clear) {
        commands.counters().add(RecorderCounters.RENDER_PASSES, 1L);
        final int slots = t.formats.colorCount();
        final int cleared = clear.clears;
        final ImageUse depthStencilUse = depthStencilUse(required);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long colors = stack.ncalloc(VkRenderingAttachmentInfo.ALIGNOF, slots, VkRenderingAttachmentInfo.SIZEOF);
            for (int i = 0; i < slots; i++) {
                final long color = colors + (long) i * VkRenderingAttachmentInfo.SIZEOF;
                attachment(color, (attached & 1 << i) != 0 ? t.color(i) : null, colorUse(i, required), (cleared & 1 << i) != 0);
                if ((cleared & 1 << i) != 0) putColor(color + VkRenderingAttachmentInfo.CLEARVALUE, clear.colors, i);
            }
            final long depth = depthOrStencil(stack, (attached & ClearPlan.DEPTH) != 0 ? t.depth : null, depthStencilUse, (cleared & ClearPlan.DEPTH) != 0);
            if ((cleared & ClearPlan.DEPTH) != 0) VkClearDepthStencilValue.ndepth(depth + VkRenderingAttachmentInfo.CLEARVALUE, clear.depth);
            final long stencil = depthOrStencil(stack, (attached & ClearPlan.STENCIL) != 0 ? t.stencil : null, depthStencilUse, (cleared & ClearPlan.STENCIL) != 0);
            if ((cleared & ClearPlan.STENCIL) != 0) VkClearDepthStencilValue.nstencil(stencil + VkRenderingAttachmentInfo.CLEARVALUE, clear.stencil);

            final long info = stack.ncalloc(VkRenderingInfo.ALIGNOF, 1, VkRenderingInfo.SIZEOF);
            VkRenderingInfo.nsType(info, VK13.VK_STRUCTURE_TYPE_RENDERING_INFO);
            area(info + VkRenderingInfo.RENDERAREA, 0, 0, t.width, t.height);
            VkRenderingInfo.nlayerCount(info, 1);
            VkRenderingInfo.ncolorAttachmentCount(info, slots);
            MemoryUtil.memPutAddress(info + VkRenderingInfo.PCOLORATTACHMENTS, colors);
            MemoryUtil.memPutAddress(info + VkRenderingInfo.PDEPTHATTACHMENT, depth);
            MemoryUtil.memPutAddress(info + VkRenderingInfo.PSTENCILATTACHMENT, stencil);
            VK13.nvkCmdBeginRendering(cmd, info);
        }
    }

    private static void area(long rect, int x, int y, int width, int height) {
        MemoryUtil.memPutInt(rect + VkRect2D.OFFSET, x);
        MemoryUtil.memPutInt(rect + VkRect2D.OFFSET + Integer.BYTES, y);
        MemoryUtil.memPutInt(rect + VkRect2D.EXTENT, width);
        MemoryUtil.memPutInt(rect + VkRect2D.EXTENT + Integer.BYTES, height);
    }

    private static long depthOrStencil(MemoryStack stack, @Nullable Attachment a, ImageUse use, boolean clear) {
        if (a == null) return MemoryUtil.NULL;
        final long info = stack.ncalloc(VkRenderingAttachmentInfo.ALIGNOF, 1, VkRenderingAttachmentInfo.SIZEOF);
        attachment(info, a, use, clear);
        return info;
    }

    private static void attachment(long info, @Nullable Attachment a, ImageUse use, boolean clear) {
        VkRenderingAttachmentInfo.nsType(info, VK13.VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO);
        if (a == null) return;
        VkRenderingAttachmentInfo.nimageView(info, a.view());
        VkRenderingAttachmentInfo.nimageLayout(info, use.layout());
        VkRenderingAttachmentInfo.nloadOp(info, clear ? VK10.VK_ATTACHMENT_LOAD_OP_CLEAR : VK10.VK_ATTACHMENT_LOAD_OP_LOAD);
        VkRenderingAttachmentInfo.nstoreOp(info, use.writes() ? VK10.VK_ATTACHMENT_STORE_OP_STORE : VK13.VK_ATTACHMENT_STORE_OP_NONE);
    }

    private boolean mark(@Nullable Attachment a, boolean write) {
        if (a == null || a.version() == null) return true;
        return write ? uses.write(a.version()) : uses.read(a.version());
    }

    private void require(@Nullable Attachment a, ImageUse use) {
        if (a != null) commands.require(a.image(), a.range(), use);
    }

    private void used(@Nullable Attachment a) {
        if (a != null) commands.layout(a.image()).usedInScope(a.range(), generation);
    }

    @Override
    public void end() {
        if (!isOpen()) return;
        final VkCommandBuffer cmd = commands.cmd();
        try {
            listener.scopeEnding();
        } finally {
            VK13.vkCmdEndRendering(cmd);
            commands.renderingEnded();
            commands.storage().scopeEnded(generation);
            targets = null;
        }
        listener.scopeEnded();
    }
}
