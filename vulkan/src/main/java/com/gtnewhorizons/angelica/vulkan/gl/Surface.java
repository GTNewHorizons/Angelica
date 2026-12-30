package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;

final class Surface {

    final ImageVersion image;
    final int level;
    private final int layer;
    final int vkFormat;
    final int width;
    final int height;

    private @Nullable Attachment sampled;
    private @Nullable Attachment sampledStencil;
    private @Nullable RenderTargets targets;

    Surface(ImageVersion image, int level, int layer, int vkFormat) {
        this.image = image;
        this.level = level;
        this.layer = layer;
        this.vkFormat = vkFormat;
        width = image.levelWidth(level);
        height = image.levelHeight(level);
    }

    boolean is(ImageVersion image, int level, int layer, int vkFormat) {
        return this.image == image && this.level == level && this.layer == layer && this.vkFormat == vkFormat;
    }

    boolean isVolume() {
        return image.glTarget() == GL12.GL_TEXTURE_3D;
    }

    boolean isLine() {
        return image.glTarget() == GL11.GL_TEXTURE_1D || image.glTarget() == GL30.GL_TEXTURE_1D_ARRAY;
    }

    int baseLayer() {
        return isVolume() ? 0 : layer;
    }

    int slice() {
        return isVolume() ? layer : 0;
    }

    SubresourceRange range() {
        return isVolume() ? image.levelRange(level) : image.layerRange(level, layer);
    }

    boolean sharesTexels(Surface other) {
        return sharesRange(other) && layer == other.layer;
    }

    boolean sharesRange(Surface other) {
        return image == other.image && level == other.level && (isVolume() || layer == other.layer);
    }

    boolean isAttachable() {
        final int usage = image.format().isColor() ? VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT : VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        return (image.usage() & usage) != 0 && (!isVolume() || (image.createFlags() & VK11.VK_IMAGE_CREATE_2D_ARRAY_COMPATIBLE_BIT) != 0);
    }

    Attachment sampled(int aspect) {
        final boolean stencil = aspect == VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        final Attachment known = stencil ? sampledStencil : sampled;
        if (known != null) return known;
        final int viewType;
        if (isVolume()) viewType = VK10.VK_IMAGE_VIEW_TYPE_3D;
        else if (isLine()) viewType = VK10.VK_IMAGE_VIEW_TYPE_1D;
        else viewType = VK10.VK_IMAGE_VIEW_TYPE_2D;
        final int swizzle = image.format().isColor() ? image.format().viewSwizzle() : Swizzle.IDENTITY;
        final long view = image.view(viewType, vkFormat, aspect, level, 1, baseLayer(), 1, swizzle);
        final Attachment made = new Attachment(image.image(), image, range(), slice(), view, vkFormat);
        if (stencil) sampledStencil = made;
        else sampled = made;
        return made;
    }

    RenderTargets targets() {
        if (targets != null) return targets;
        final FormatInfo format = image.format();
        final int viewType = isLine() ? VK10.VK_IMAGE_VIEW_TYPE_1D : VK10.VK_IMAGE_VIEW_TYPE_2D;
        final long view = image.view(viewType, vkFormat, format.storageAspects(), level, 1, layer, 1, Swizzle.IDENTITY);
        final Attachment a = new Attachment(image.image(), image, range(), slice(), view, vkFormat);
        final Attachment[] colors = format.isColor() ? new Attachment[] {a} : new Attachment[0];
        return targets = new RenderTargets(colors, format.hasDepth() ? a : null, format.hasStencil() ? a : null, width, height, true);
    }
}
