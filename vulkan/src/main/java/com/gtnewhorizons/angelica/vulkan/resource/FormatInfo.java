package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;

public record FormatInfo(int glFormat, int baseFormat, Storage storage, @Nullable TexelLayout texels, int held, int viewSwizzle, int features, boolean isSubstitute, boolean losesPrecision, GlSizes sizes, NumericType glNumeric) {

    public static final int BASE_FEATURES = VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK11.VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | VK11.VK_FORMAT_FEATURE_TRANSFER_DST_BIT;

    private static final int[] LINEAR_SRGB = {
        VK10.VK_FORMAT_R8_UNORM, VK10.VK_FORMAT_R8_SRGB,
        VK10.VK_FORMAT_R8G8_UNORM, VK10.VK_FORMAT_R8G8_SRGB,
        VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_SRGB,
        VK10.VK_FORMAT_B8G8R8A8_UNORM, VK10.VK_FORMAT_B8G8R8A8_SRGB};

    public static final int VIEWED_AS_OTHER_FORMAT = 1 << 31;

    static final int HELD_ZERO = 4;
    static final int HELD_ONE = 5;

    public enum NumericType {
        UNORM(GL30.GL_UNSIGNED_NORMALIZED, Spvc.SPVC_BASETYPE_FP32), SNORM(GL31.GL_SIGNED_NORMALIZED, Spvc.SPVC_BASETYPE_FP32), FLOAT(GL11.GL_FLOAT, Spvc.SPVC_BASETYPE_FP32),
        UINT(GL11.GL_UNSIGNED_INT, Spvc.SPVC_BASETYPE_UINT32), SINT(GL11.GL_INT, Spvc.SPVC_BASETYPE_INT32);

        final int glType;
        public final int spvcType;

        NumericType(int glType, int spvcType) {
            this.glType = glType;
            this.spvcType = spvcType;
        }

        public boolean isInteger() {
            return this == UINT || this == SINT;
        }
    }

    public record GlSizes(int red, int green, int blue, int alpha, int luminance, int intensity, int depth, int stencil, int sharedSize) {}

    FormatInfo with(int moreFeatures) {
        return new FormatInfo(glFormat, baseFormat, storage, texels, held, viewSwizzle, features | moreFeatures, isSubstitute, losesPrecision, sizes, glNumeric);
    }

    boolean isStorable() {
        return (features & VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0;
    }

    boolean isViewedAsOtherFormat() {
        return (features & VIEWED_AS_OTHER_FORMAT) != 0;
    }

    public int vkFormat() {
        return storage.vkFormat();
    }

    public NumericType numeric() {
        return storage.numeric();
    }

    public int channels() {
        return storage.channels();
    }

    public int texelBytes() {
        return storage.texelBytes();
    }

    public int glComponentType() {
        return !isColor() && !hasDepth() ? GL11.GL_NONE : glNumeric.glType;
    }

    public boolean isColor() {
        return sizes.depth() == 0 && sizes.stencil() == 0;
    }

    public boolean isInteger() {
        return isColor() && storage.numeric().isInteger();
    }

    public boolean isSrgb() {
        return linearVkFormat(storage.vkFormat()) != storage.vkFormat();
    }

    public boolean hasDepth() {
        return sizes.depth() != 0;
    }

    public boolean hasStencil() {
        return sizes.stencil() != 0;
    }

    public int glAspects() {
        if (isColor()) return VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        return (hasDepth() ? VK10.VK_IMAGE_ASPECT_DEPTH_BIT : 0) | (hasStencil() ? VK10.VK_IMAGE_ASPECT_STENCIL_BIT : 0);
    }

    public int storageAspects() {
        return storage.aspects();
    }

    public int copyBytes(int aspect) {
        return switch (aspect) {
            case VK10.VK_IMAGE_ASPECT_STENCIL_BIT -> 1;
            case VK10.VK_IMAGE_ASPECT_DEPTH_BIT -> storage.vkFormat() == VK10.VK_FORMAT_D16_UNORM ? 2 : 4;
            default -> storage.texelBytes();
        };
    }

    public int attachmentFeature() {
        return isColor() ? VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT : VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT;
    }

    public boolean filterable() {
        return (features & VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT) != 0;
    }

    public boolean blittable() {
        final int blit = VK10.VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT;
        return (features & blit) == blit;
    }

    public boolean hasPaddedAlpha() {
        return storage.channels() == 4 && isColor() && sizes.alpha() == 0 && sizes.intensity() == 0;
    }

    public int usage() {
        int usage = VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK10.VK_IMAGE_USAGE_SAMPLED_BIT | attachmentUsage(features);
        if (isStorable()) usage |= VK10.VK_IMAGE_USAGE_STORAGE_BIT;
        return usage;
    }

    static int attachmentUsage(int features) {
        int usage = 0;
        if ((features & VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT) != 0) usage |= VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
        if ((features & VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT) != 0) usage |= VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        return usage;
    }

    public int heldChannel(int storageChannel) {
        return held >>> (storageChannel << 2) & 0xF;
    }

    float clamp(float value) {
        return switch (glNumeric) {
            case UNORM -> Math.clamp(value, 0.0f, 1.0f);
            case SNORM -> Math.clamp(value, -1.0f, 1.0f);
            default -> value;
        };
    }

    public void storageColor(int[] rgbaBits, int[] outBits) {
        final boolean integer = isInteger();
        for (int i = 0; i < 4; i++) {
            final int source = heldChannel(i);
            if (source == HELD_ZERO) outBits[i] = 0;
            else if (source == HELD_ONE) outBits[i] = integer ? 1 : Float.floatToRawIntBits(1.0f);
            else outBits[i] = integer ? rgbaBits[source] : Float.floatToRawIntBits(clamp(Float.intBitsToFloat(rgbaBits[source])));
        }
    }

    public static int linearVkFormat(int vkFormat) {
        for (int i = 0; i < LINEAR_SRGB.length; i += 2) {
            if (LINEAR_SRGB[i + 1] == vkFormat) return LINEAR_SRGB[i];
        }
        return vkFormat;
    }

    @Override
    public String toString() {
        return "FormatInfo[gl 0x" + Integer.toHexString(glFormat) + " -> vk " + storage.vkFormat() + "]";
    }

    record Storage(int vkFormat, int channels, TexelLayout texels, int texelBytes, NumericType numeric, int aspects) {}
}
