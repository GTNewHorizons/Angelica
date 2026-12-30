package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTTextureSRGBR8;
import org.lwjgl.opengl.EXTTextureSRGBRG8;
import org.lwjgl.opengl.EXTTextureStorage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

@Accessors(fluent = true)
final class RenderbufferObject {

    record Storage(int width, int height, int internalFormat, @Nullable FormatInfo format, @Nullable ImageVersion image) {}

    final int name;
    volatile int stamp;
    @Getter(AccessLevel.PACKAGE) private volatile @Nullable Storage storage;
    private int attachments;
    private boolean deleted;

    RenderbufferObject(int name) {
        this.name = name;
    }

    static int check(int internalFormat, int width, int height, int samples, int maxSize) {
        if (!isRenderable(internalFormat)) return GL11.GL_INVALID_ENUM;
        return width < 0 || width > maxSize || height < 0 || height > maxSize || samples < 0 ? GL11.GL_INVALID_VALUE : GL11.GL_NO_ERROR;
    }

    static boolean isRenderable(int internalFormat) {
        return switch (internalFormat) {
            case 3, 4, GL12.GL_BGRA, EXTTextureStorage.GL_BGRA8_EXT, GL21.GL_SRGB, GL21.GL_SRGB_ALPHA, EXTTextureSRGBR8.GL_SR8_EXT, EXTTextureSRGBRG8.GL_SRG8_EXT -> false;
            default -> switch (TextureChecks.baseFormat(internalFormat)) {
                case GL11.GL_RED, GL30.GL_RG, GL11.GL_RGB, GL11.GL_RGBA, GL11.GL_DEPTH_COMPONENT, GL30.GL_DEPTH_STENCIL, GL11.GL_STENCIL_INDEX -> true;
                default -> false;
            };
        };
    }

    static @Nullable FormatInfo format(FormatTable formats, int internalFormat) {
        final FormatInfo any = formats.resolve(internalFormat);
        if (any == null) return null;
        final FormatInfo attachable = formats.resolve(internalFormat, any.attachmentFeature());
        return attachable != null ? attachable : any;
    }

    int define(TextureUploads u, FormatTable formats, int internalFormat, int width, int height) {
        final Storage old = storage;
        if (old != null && old.internalFormat == internalFormat && old.width == width && old.height == height) return GL11.GL_NO_ERROR;
        final FormatInfo format = format(formats, internalFormat);
        ImageVersion image = null;
        if (format != null && width > 0 && height > 0) {
            final ImageResult result = u.create("renderbuffer " + name, GL30.GL_RENDERBUFFER, format, width, height, 1, 1);
            if (result instanceof ImageVersion created) image = created;
            else if (result != ImageFailure.UNSUPPORTED) return TextureObject.error(result);
        }
        replace(u, new Storage(width, height, internalFormat, format, image));
        return GL11.GL_NO_ERROR;
    }

    private synchronized void replace(TextureUploads u, @Nullable Storage next) {
        final Storage old = storage;
        storage = next;
        stamp = stamp + 1;
        if (old != null && old.image != null) u.retire(old.image);
        if (next != null) freeUnused(u);
    }

    private void freeUnused(TextureUploads u) {
        if (deleted && attachments == 0) replace(u, null);
    }

    boolean lacksDepthOrStencil() {
        final Storage s = storage;
        return s != null && s.format != null && !(s.format.hasDepth() && s.format.hasStencil());
    }

    synchronized void attached() {
        attachments++;
    }

    synchronized void detached(TextureUploads u) {
        attachments--;
        freeUnused(u);
    }

    synchronized void delete(TextureUploads u) {
        deleted = true;
        freeUnused(u);
    }

    synchronized void destroy() {
        final Storage last = storage;
        storage = null;
        if (last != null && last.image != null) last.image.destroy();
    }
}
