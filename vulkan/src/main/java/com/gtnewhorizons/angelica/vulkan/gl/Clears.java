package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.gl.InternalPasses.PassProgram;
import com.gtnewhorizons.angelica.vulkan.pipeline.ClearPlan;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

final class Clears {

    private final VulkanSession session;
    private final RecorderState r;
    private final ClearPlan plan = new ClearPlan();
    final PassDraw pass;

    Clears(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        pass = new PassDraw(session, r);
    }

    void clear(int mask) {
        if ((mask & ~(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) != 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        session.passes.prepare();
        final GLContextState c = GLStateManager.ctx();
        RenderTargets t;
        try {
            do {
                t = (mask & GL11.GL_COLOR_BUFFER_BIT) == 0 ? session.framebuffers.drawDepthStencil(c) : session.framebuffers.draw(c, c.drawFramebuffer);
            } while (t != null && !clear(c, t, mask));
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    boolean clear(GLContextState c, RenderTargets t, int mask) {
        fill(plan, c, t, mask);
        return switch (r.scope.clear(plan)) {
            case DONE -> true;
            case TARGETS_REPLACED -> false;
            case NEEDS_DRAW -> drawMasked(t);
        };
    }

    static void fill(ClearPlan plan, GLContextState c, RenderTargets t, int mask) {
        plan.begin(t);
        if (IssuedState.scissorEnabled(c, 0)) plan.scissor(IssuedState.scissor(c, 0, 0), IssuedState.scissor(c, 0, 1), IssuedState.scissor(c, 0, 2), IssuedState.scissor(c, 0, 3));
        if ((mask & GL11.GL_COLOR_BUFFER_BIT) != 0) {
            for (int slot = 0, slots = t.formats.colorCount(); slot < slots; slot++) {
                final Attachment color = t.color(slot);
                if (color == null) continue;
                plan.color(slot, Framebuffers.image(color).format(), c.clearColor.getRed(), c.clearColor.getGreen(), c.clearColor.getBlue(), c.clearColor.getAlpha(), writeMask(c, slot));
            }
        }
        if ((mask & GL11.GL_DEPTH_BUFFER_BIT) != 0) plan.depth((float) c.depthState.getClearValue(), c.depthState.isEnabled());
        if ((mask & GL11.GL_STENCIL_BUFFER_BIT) != 0) plan.stencil(c.stencilState.getClearValue(), c.stencilState.getWriteMaskFront());
    }

    private static int writeMask(GLContextState c, int slot) {
        final int gl = IssuedState.colorMask(c, slot);
        return GlToVk.colorWriteMask((gl & IssuedState.MASK_RED) != 0, (gl & IssuedState.MASK_GREEN) != 0, (gl & IssuedState.MASK_BLUE) != 0, (gl & IssuedState.MASK_ALPHA) != 0);
    }

    private boolean drawMasked(RenderTargets t) {
        int floats = 0;
        int ints = 0;
        int uints = 0;
        for (int left = plan.colorsToDraw(); left != 0; left &= left - 1) {
            final int slot = Integer.numberOfTrailingZeros(left);
            switch (Framebuffers.image(t.color(slot)).format().numeric()) {
                case SINT -> ints |= 1 << slot;
                case UINT -> uints |= 1 << slot;
                default -> floats |= 1 << slot;
            }
        }
        boolean stencil = plan.drawsStencil();
        if (ints != 0) {
            if (!draw(session.passes.clearInt, ints, stencil, t)) return false;
            stencil = false;
        }
        if (uints != 0) {
            if (!draw(session.passes.clearUint, uints, stencil, t)) return false;
            stencil = false;
        }
        return floats == 0 && !stencil || draw(session.passes.clearFloat, floats, stencil, t);
    }

    private boolean draw(PassProgram kind, int slots, boolean stencil, RenderTargets t) {
        pass.begin(kind, slots, t);
        pass.scissor(plan.x(), plan.y(), plan.width(), plan.height());
        for (int left = slots; left != 0; left &= left - 1) {
            final int slot = Integer.numberOfTrailingZeros(left);
            pass.colorMask(slot, plan.colorMask(slot));
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(pass.constants() + (slot * 4L + i) * Integer.BYTES, plan.colorBits(slot, i));
            }
        }
        if (stencil) pass.stencil(plan.stencil(), plan.stencilMask());
        return pass.draw();
    }
}
