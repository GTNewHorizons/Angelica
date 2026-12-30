package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.ImageAllocator;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;

@Accessors(fluent = true)
public final class Fbo0Target {

    public static final int COLOR_FORMAT = GL11.GL_RGBA8;
    public static final int DEPTH_STENCIL_FORMAT = GL30.GL_DEPTH24_STENCIL8;

    private final Recorders recorders;
    @Getter private final ImageVersion color;
    @Getter private final ImageVersion depthStencil;

    private Fbo0Target(Recorders recorders, ImageVersion color, ImageVersion depthStencil) {
        this.recorders = recorders;
        this.color = color;
        this.depthStencil = depthStencil;
    }

    public static Fbo0Target create(ImageAllocator images, FormatTable formats, Recorders recorders, int width, int height) {
        final ImageVersion color = image(images, formats, "FBO 0 color", COLOR_FORMAT, VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT, width, height);
        final ImageVersion depthStencil;
        try {
            depthStencil = image(images, formats, "FBO 0 depth/stencil", DEPTH_STENCIL_FORMAT, VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT, width, height);
        } catch (Throwable t) {
            color.destroy();
            throw t;
        }
        return new Fbo0Target(recorders, color, depthStencil);
    }

    static FormatInfo format(FormatTable formats, int internalFormat, int attachmentFeature) {
        final FormatInfo format = formats.resolve(internalFormat, attachmentFeature);
        if (format == null) throw new IllegalStateException("The device has no format for FBO 0 that can be attached and copied: 0x" + Integer.toHexString(internalFormat));
        return format;
    }

    private static ImageVersion image(ImageAllocator images, FormatTable formats, String name, int internalFormat, int attachmentFeature, int width, int height) {
        final FormatInfo info = format(formats, internalFormat, attachmentFeature);
        final ImageResult result = images.create(name, GL11.GL_TEXTURE_2D, info, width, height, 1, 1);
        if (!(result instanceof ImageVersion image)) throw new IllegalStateException(name + " of " + width + "x" + height + " cannot be created: " + result);
        if ((image.usage() & (VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT)) == 0) {
            image.destroy();
            throw new IllegalStateException(name + " of " + width + "x" + height + " cannot be an attachment");
        }
        return image;
    }

    public int width() {
        return color.width();
    }

    public int height() {
        return color.height();
    }

    public long colorView() {
        return view(color);
    }

    public long depthStencilView() {
        return view(depthStencil);
    }

    private static long view(ImageVersion image) {
        return image.view(VK10.VK_IMAGE_VIEW_TYPE_2D, image.format().vkFormat(), image.format().glAspects(), 0, 1, 0, 1, Swizzle.IDENTITY);
    }

    public void retire() {
        recorders.retire(color, color);
        recorders.retire(depthStencil, depthStencil);
    }
}
