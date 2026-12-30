package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

final class ReadPixels {

    private final VulkanSession session;
    private final RecorderState r;
    private final TextureReadback transfer;

    ReadPixels(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        transfer = r.textureReadback;
    }

    void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        toClient(x, y, width, height, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        final BufferObject buffer = session.buffers.get(IssuedState.boundBuffer(GLStateManager.ctx(), GL21.GL_PIXEL_PACK_BUFFER));
        try {
            while (prepare(x, y, width, height, format, type)) {
                if (!transfer.fits(buffer, pixelBufferOffset) || transfer.toBuffer(buffer, pixelBufferOffset)) return;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private void toClient(int x, int y, int width, int height, int format, int type, long pixels, long capacity) {
        try {
            while (prepare(x, y, width, height, format, type)) {
                if (pixels == 0L || transfer.toClient(pixels, capacity)) return;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private boolean prepare(int x, int y, int width, int height, int format, int type) {
        if (width < 0 || height < 0) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        final GLContextState c = GLStateManager.ctx();
        final RenderTargets targets = session.framebuffers.read(c, c.readFramebuffer);
        if (targets == null) return false;
        final Surface source = source(c, targets, format);
        if (GlErrors.record(check(targets, source, format, type))) return false;
        final int left = Math.max(x, 0);
        final int bottom = Math.max(y, 0);
        final int columns = (int) (Math.min((long) x + width, source.width) - left);
        final int rows = (int) (Math.min((long) y + height, source.height) - bottom);
        if (columns <= 0 || rows <= 0) return false;
        transfer.region.set(source.level, source.baseLayer(), 1, left, bottom, source.slice(), columns, rows, 1, TextureReadback.aspects(format));
        transfer.describe(source.image, format, type, width, false, (long) bottom - y, (long) left - x, true);
        return true;
    }

    private @Nullable Surface source(GLContextState c, RenderTargets targets, int format) {
        final Attachment a;
        if (PixelCodec.isDepthFormat(format) || PixelCodec.isDepthStencilFormat(format)) a = targets.depth;
        else if (PixelCodec.isStencilFormat(format)) a = targets.stencil;
        else a = Blits.readColor(session, c, c.readFramebuffer);
        return a == null ? null : r.blits.images.surface(a);
    }

    private static int check(RenderTargets targets, @Nullable Surface source, int format, int type) {
        if (source == null) return GL11.GL_INVALID_OPERATION;
        final int error = PixelCodec.checkFormatAndType(format, type);
        if (error != GL11.GL_NO_ERROR) return error;
        if (PixelCodec.isDepthStencilFormat(format) && targets.stencil == null) return GL11.GL_INVALID_OPERATION;
        return PixelCodec.isColorFormat(format) && PixelCodec.isIntegerFormat(format) != source.image.format().isInteger() ? GL11.GL_INVALID_OPERATION : GL11.GL_NO_ERROR;
    }
}
