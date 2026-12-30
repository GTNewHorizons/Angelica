package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect.Path;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

final class Blits {

    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;

    private final VulkanSession session;
    final ImageBlits images;
    private final BlitRect rect = new BlitRect();

    Blits(VulkanSession session, RecorderState r) {
        this.session = session;
        images = new ImageBlits(session, r);
    }

    void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final GLContextState c = GLStateManager.ctx();
        blit(c, c.readFramebuffer, c.drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final Framebuffers framebuffers = session.framebuffers;
        if (readFramebuffer != 0 && !framebuffers.isFramebuffer(readFramebuffer) || drawFramebuffer != 0 && !framebuffers.isFramebuffer(drawFramebuffer)) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        blit(GLStateManager.ctx(), readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    private void blit(GLContextState c, int readName, int drawName, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final Framebuffers framebuffers = session.framebuffers;
        try {
            while (true) {
                final RenderTargets draw = framebuffers.draw(c, drawName);
                final RenderTargets read = draw == null ? null : framebuffers.read(c, readName);
                if (read == null) return;
                rect.set(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, read.width, read.height, draw.width, draw.height, IssuedState.scissorEnabled(c, 0),
                    IssuedState.scissor(c, 0, 0), IssuedState.scissor(c, 0, 1), IssuedState.scissor(c, 0, 2), IssuedState.scissor(c, 0, 3));
                final Attachment color = (mask & COLOR) == 0 ? null : readColor(session, c, readName);
                final boolean srgb = c.framebufferSrgbState.isEnabled();
                final int error = check(read, draw, color, mask, filter, srgb);
                if (GlErrors.record(error)) return;
                if (blit(read, draw, color, mask, filter, srgb)) return;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private int check(RenderTargets read, RenderTargets draw, @Nullable Attachment color, int mask, int filter, boolean srgb) {
        if (filter != GL11.GL_NEAREST && filter != GL11.GL_LINEAR) return GL11.GL_INVALID_ENUM;
        if ((mask & ~(COLOR | DEPTH | STENCIL)) != 0) return GL11.GL_INVALID_VALUE;
        if ((mask & (DEPTH | STENCIL)) != 0 && filter != GL11.GL_NEAREST) return GL11.GL_INVALID_OPERATION;
        if (color != null) {
            for (int slot = 0, slots = draw.formats.colorCount(); slot < slots; slot++) {
                if (draw.color(slot) != null && isInvalid(color, draw.color(slot), COLOR, filter, srgb)) return GL11.GL_INVALID_OPERATION;
            }
        }
        if ((mask & STENCIL) != 0 && read.stencil != null && draw.stencil != null && isInvalid(read.stencil, draw.stencil, STENCIL, filter, srgb)) return GL11.GL_INVALID_OPERATION;
        if ((mask & DEPTH) != 0 && read.depth != null && draw.depth != null && isInvalid(read.depth, draw.depth, DEPTH, filter, srgb)) return GL11.GL_INVALID_OPERATION;
        return GL11.GL_NO_ERROR;
    }

    private boolean isInvalid(Attachment from, Attachment to, int buffer, int filter, boolean srgb) {
        return rect.path(Framebuffers.image(from).format(), Framebuffers.image(to).format(), buffer, filter, srgb, false) == Path.INVALID_OPERATION;
    }

    private boolean blit(RenderTargets read, RenderTargets draw, @Nullable Attachment color, int mask, int filter, boolean srgb) {
        if (color != null) {
            final Surface from = images.surface(color);
            for (int slot = 0, slots = draw.formats.colorCount(); slot < slots; slot++) {
                final Attachment to = draw.color(slot);
                if (to != null && !images.blit(from, images.surface(to), rect, COLOR, filter, srgb, read.width, read.height)) return false;
            }
        }
        int buffers = 0;
        if (read.depth != null && draw.depth != null) buffers |= mask & DEPTH;
        if (read.stencil != null && draw.stencil != null) buffers |= mask & STENCIL;
        if (buffers == 0) return true;
        return images.blit(images.surface(read.depthStencil()), images.surface(draw.depthStencil()), rect, buffers, filter, srgb, read.width, read.height);
    }

    static @Nullable Attachment readColor(VulkanSession session, GLContextState c, int framebuffer) {
        if (framebuffer == 0) {
            final int buffer = c.defaultFramebufferState.readBuffer;
            if (buffer == GL11.GL_FRONT || buffer == GL11.GL_FRONT_LEFT) Approximation.FRONT_BUFFER_READ.report();
        }
        return session.framebuffers.readColor(c, framebuffer);
    }
}
