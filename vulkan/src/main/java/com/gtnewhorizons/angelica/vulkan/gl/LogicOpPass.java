package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpLowering;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.BindingSpec;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineBinder.Descriptors;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.lwjgl.opengl.GL11;

import java.util.List;

final class LogicOpPass implements RecorderLayer {

    private final RecorderState r;
    private final ScratchImage[] scratch = new ScratchImage[LogicOpLowering.MAX_LOCATIONS];
    private final Surface[] copies = new Surface[LogicOpLowering.MAX_LOCATIONS];
    private final BlitRect whole = new BlitRect();

    LogicOpPass(VulkanSession session, RecorderState r) {
        this.r = r;
        for (int slot = 0; slot < scratch.length; slot++) {
            scratch[slot] = new ScratchImage(session, "logic op target");
        }
        r.recorder.addLayer(this);
    }

    static long key(GLContextState c, RenderTargets t, PipelineState s) {
        final int op = LogicOpKey.mesaOp(c.logicOpMode.getValue());
        if (op == LogicOpKey.OP_COPY) return 0L;
        long classes = 0L;
        for (int slot = 0, slots = t.formats.colorCount(); slot < slots; slot++) {
            if (s.writeMask[slot] == 0) continue;
            final Attachment target = t.color(slot);
            if (!takesLogicOps(target)) continue;
            final int formatClass = formatClass(target);
            if (formatClass == 0) Approximation.LOGIC_OP.report();
            else classes = LogicOpKey.withClass(classes, slot, formatClass);
        }
        return classes == 0L ? 0L : classes | op;
    }

    private static boolean takesLogicOps(Attachment target) {
        return Framebuffers.image(target).format().glNumeric() != NumericType.FLOAT && FormatInfo.linearVkFormat(target.format()) == target.format();
    }

    private static int formatClass(Attachment target) {
        return LogicOpKey.classOf(Framebuffers.image(target).format().texels());
    }

    boolean copyTargets(RenderTargets t, ProgramStages stages) {
        final List<BindingSpec> read = stages.layout.spec().set2().bindings();
        if (read.isEmpty()) return true;
        final ImageBlits images = r.blits.images;
        whole.set(0, 0, t.width, t.height, 0, 0, t.width, t.height, t.width, t.height, t.width, t.height, false, 0, 0, 0, 0);
        for (int i = 0; i < read.size(); i++) {
            final int slot = read.get(i).binding();
            final Surface target = images.surface(t.color(slot));
            final Surface copy = images.surface(scratch[slot].get(target, GL11.GL_TEXTURE_2D), 0, 0, target.vkFormat);
            if (!images.blit(target, copy, whole, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST, false, t.width, t.height)) return false;
            copies[slot] = copy;
        }
        final Descriptors set = r.graphics.set2();
        set.begin();
        for (int i = 0; i < read.size(); i++) {
            final BindingSpec binding = read.get(i);
            final Surface copy = copies[binding.binding()];
            if (!r.recorder.uses().read(copy.image)) return false;
            r.recorder.commands().require(copy.image.image(), copy.range(), ImageUse.SAMPLED);
            set.image(binding.binding(), 0, binding.type(), copy.image.serial, copy.targets().color(0).view(), 0L, ImageUse.SAMPLED.layout());
        }
        return true;
    }

    @Override
    public void rolled(RecordingEpochs epochs) {
        for (ScratchImage image : scratch) {
            image.rolled();
        }
    }

    @Override
    public void destroy() {
        for (ScratchImage image : scratch) {
            image.destroy();
        }
    }
}
