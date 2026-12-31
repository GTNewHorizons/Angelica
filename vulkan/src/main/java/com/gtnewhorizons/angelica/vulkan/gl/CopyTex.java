package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

final class CopyTex {

    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;

    private final VulkanSession session;
    private final RecorderState r;
    private final BlitRect rect = new BlitRect();

    CopyTex(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
    }

    void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        image(1, target, level, internalFormat, x, y, width, 1, border);
    }

    void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        image(2, target, level, internalFormat, x, y, width, height, border);
    }

    void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        subImage(1, target, level, xoffset, 0, 0, x, y, width, 1);
    }

    void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        subImage(2, target, level, xoffset, yoffset, 0, x, y, width, height);
    }

    void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        subImage(3, target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        final TextureObject t = session.textures.get(texture);
        if (t == null || !TextureChecks.isSubImageTarget(2, t.target)) GlErrors.record(GL11.GL_INVALID_OPERATION);
        else subImage(t, t.target, level, xoffset, yoffset, 0, x, y, width, height);
    }

    private boolean isLevel(int target, int level) {
        return level >= 0 && level < session.textures.checks.maxLevels(target);
    }

    private void image(int dimensions, int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        if (!TextureChecks.isSubImageTarget(dimensions, target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        if (!isLevel(target, level)) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState c = GLStateManager.ctx();
        final RenderTargets read = session.framebuffers.read(c, c.readFramebuffer);
        if (read == null) return;
        final TextureObject t = session.textures.bound(c, TextureChecks.objectTarget(target));
        final TextureUploads uploads = r.textureUploads;
        final int face = TextureObject.faceOf(target);
        final FormatInfo info = uploads.format(t, face, level, internalFormat, GL11.GL_NONE);
        final int base = TextureChecks.baseFormat(internalFormat);
        final Surface from = base < 0 ? null : source(c, read, base, info);
        final int error = imageError(from, t, target, level, internalFormat, base, info, width, height, border);
        if (GlErrors.record(error)) return;
        try {
            if (uploads.define(t, face, level, width, height, 1, internalFormat, info)) copy(c, read, from, t, face, level, 0, 0, 0, x, y, width, height);
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private int imageError(@Nullable Surface from, TextureObject t, int target, int level, int internalFormat, int base, @Nullable FormatInfo info, int width, int height, int border) {
        if (border != 0) return GL11.GL_INVALID_VALUE;
        if (base < 0 || internalFormat >= 1 && internalFormat <= 4) return GL11.GL_INVALID_ENUM;
        if (from == null) return GL11.GL_INVALID_OPERATION;
        final boolean integer = info != null && info.isInteger();
        final int error = TextureChecks.imageFormats(target, internalFormat, integer, pixelFormat(base, integer), t.immutableLevels != 0);
        if (error != GL11.GL_NO_ERROR) return error;
        if (width < 0 || height < 0 || !session.textures.checks.isLegalSize(target, level, width, height, 1)) return GL11.GL_INVALID_VALUE;
        return info == null ? GL11.GL_OUT_OF_MEMORY : GL11.GL_NO_ERROR;
    }

    private static int pixelFormat(int base, boolean integer) {
        if (!PixelCodec.isColorFormat(base)) return base;
        return integer ? GL30.GL_RGBA_INTEGER : GL11.GL_RGBA;
    }

    private void subImage(int dimensions, int target, int level, int dstX, int dstY, int dstZ, int x, int y, int width, int height) {
        if (!TextureChecks.isSubImageTarget(dimensions, target)) GlErrors.record(GL11.GL_INVALID_ENUM);
        else subImage(session.textures.bound(GLStateManager.ctx(), TextureChecks.objectTarget(target)), target, level, dstX, dstY, dstZ, x, y, width, height);
    }

    private void subImage(TextureObject t, int target, int level, int dstX, int dstY, int dstZ, int x, int y, int width, int height) {
        final GLContextState c = GLStateManager.ctx();
        final RenderTargets read = session.framebuffers.read(c, c.readFramebuffer);
        if (read == null) return;
        final int face = TextureObject.faceOf(target);
        final Level image = t.level(face, level);
        final Surface from = image == null ? null : source(c, read, TextureChecks.baseFormat(image.internalFormat()), image.format());
        final int error = subImageError(from, target, level, image, dstX, dstY, dstZ, width, height);
        if (GlErrors.record(error)) return;
        try {
            copy(c, read, from, t, face, level, dstX, dstY, dstZ, x, y, width, height);
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private int subImageError(@Nullable Surface from, int target, int level, @Nullable Level image, int dstX, int dstY, int dstZ, int width, int height) {
        if (!isLevel(target, level)) return GL11.GL_INVALID_VALUE;
        if (image == null) return GL11.GL_INVALID_OPERATION;
        if (width < 0 || height < 0) return GL11.GL_INVALID_VALUE;
        final int error = TextureChecks.subImageErrorAfterBuffer(image, dstX, dstY, dstZ, width, height, 1, pixelFormat(TextureChecks.baseFormat(image.internalFormat()), image.format().isInteger()));
        return error == GL11.GL_NO_ERROR && from == null ? GL11.GL_INVALID_OPERATION : error;
    }

    private @Nullable Surface source(GLContextState c, RenderTargets read, int base, @Nullable FormatInfo to) {
        final Attachment a;
        if (PixelCodec.isColorFormat(base)) {
            a = Blits.readColor(session, c, c.readFramebuffer);
            if (a == null || to != null && Framebuffers.image(a).format().numeric().spvcType != to.numeric().spvcType) return null;
        } else {
            if (!PixelCodec.isStencilFormat(base) && read.depth == null || !PixelCodec.isDepthFormat(base) && read.stencil == null) return null;
            a = read.depthStencil();
        }
        return asStored(Framebuffers.image(a), a.range().baseLevel(), a.range().baseLayer() + a.slice());
    }

    Surface asStored(ImageVersion image, int level, int layer) {
        return r.blits.images.surface(image, level, layer, FormatInfo.linearVkFormat(image.format().vkFormat()));
    }

    private void copy(GLContextState c, RenderTargets read, Surface from, TextureObject t, int face, int level, int dstX, int dstY, int dstZ, int x, int y, int width, int height) {
        if (width == 0 || height == 0 || x >= read.width || y >= read.height) return;
        while (true) {
            final Level l = t.level(face, level);
            if (l == null || l.image() == null || copyRows(read, from, t, l, dstX, dstY, dstZ, x, y, width, height)) return;
            if (session.framebuffers.status(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return;
            read = session.framebuffers.read(c, c.readFramebuffer);
            from = read == null ? null : source(c, read, TextureChecks.baseFormat(l.internalFormat()), l.format());
            if (from == null) return;
        }
    }

    private boolean copyRows(RenderTargets read, Surface from, TextureObject t, Level l, int dstX, int dstY, int dstZ, int x, int y, int width, int height) {
        if (t.target != GL30.GL_TEXTURE_1D_ARRAY) {
            final int layer = t.target == GL12.GL_TEXTURE_3D ? dstZ : l.baseLayer() + dstZ;
            rect.set(x, y, x + width, y + height, dstX, dstY, dstX + width, dstY + height, read.width, read.height, l.width(), l.height(), false, 0, 0, 0, 0);
            return copyInto(read.width, read.height, from, t, asStored(l.image(), l.imageLevel(), layer));
        }
        for (int row = 0; row < height; row++) {
            rect.set(x, y + row, x + width, y + row + 1, dstX, 0, dstX + width, 1, read.width, read.height, l.width(), 1, false, 0, 0, 0, 0);
            if (!copyInto(read.width, read.height, from, t, asStored(l.image(), l.imageLevel(), dstY + row))) return false;
        }
        return true;
    }

    static int buffers(FormatInfo format) {
        if (format.isColor()) return COLOR;
        return (format.hasDepth() ? DEPTH : 0) | (format.hasStencil() ? STENCIL : 0);
    }

    boolean copy(Surface from, TextureObject t, Surface to, int srcX, int srcY, int dstX, int dstY, int width, int height) {
        rect.set(srcX, srcY, srcX + width, srcY + height, dstX, dstY, dstX + width, dstY + height, from.width, from.height, to.width, to.height, false, 0, 0, 0, 0);
        return copyInto(from.width, from.height, from, t, to);
    }

    private boolean copyInto(int readWidth, int readHeight, Surface from, TextureObject t, Surface to) {
        final FormatInfo format = to.image.format();
        final int buffers = buffers(format);
        final ImageBlits blits = r.blits.images;
        final int feature = format.attachmentFeature();
        if ((format.features() & feature) == 0 && ImageBlits.draws(from, to, rect, buffers)) {
            if (r.textureUploads.require(t, feature)) return false;
            if (t.stillRequires(format, feature)) return true;
        }
        return blits.blit(from, to, rect, buffers, GL11.GL_NEAREST, false, readWidth, readHeight);
    }
}
