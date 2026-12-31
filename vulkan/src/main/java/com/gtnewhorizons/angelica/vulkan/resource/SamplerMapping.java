package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL44;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

public final class SamplerMapping {

    public record Limits(float maxAnisotropy, float maxLodBias, boolean mipLodBias, boolean mirrorClampToEdge, boolean nonSeamlessCubeMap) {

        public static Limits of(VkCaps caps) {
            return new Limits(caps.limits().maxSamplerAnisotropy(), caps.limits().maxSamplerLodBias(), caps.has(DeviceFeature.SAMPLER_MIP_LOD_BIAS), caps.has(DeviceFeature.SAMPLER_MIRROR_CLAMP_TO_EDGE), caps.has(DeviceFeature.NON_SEAMLESS_CUBE_MAP));
        }
    }

    public static final class Desc {
        int magFilter;
        int minFilter;
        int mipmapMode;
        int addressU;
        int addressV;
        int addressW;
        float mipLodBias;
        float maxAnisotropy;
        boolean compareEnable;
        int compareOp;
        float minLod;
        float maxLod;
        int borderColor;
        boolean nonSeamless;

        Desc copy() {
            final Desc c = new Desc();
            c.magFilter = magFilter;
            c.minFilter = minFilter;
            c.mipmapMode = mipmapMode;
            c.addressU = addressU;
            c.addressV = addressV;
            c.addressW = addressW;
            c.mipLodBias = mipLodBias;
            c.maxAnisotropy = maxAnisotropy;
            c.compareEnable = compareEnable;
            c.compareOp = compareOp;
            c.minLod = minLod;
            c.maxLod = maxLod;
            c.borderColor = borderColor;
            c.nonSeamless = nonSeamless;
            return c;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Desc d && magFilter == d.magFilter && minFilter == d.minFilter && mipmapMode == d.mipmapMode && addressU == d.addressU
                && addressV == d.addressV && addressW == d.addressW && Float.floatToIntBits(mipLodBias) == Float.floatToIntBits(d.mipLodBias)
                && Float.floatToIntBits(maxAnisotropy) == Float.floatToIntBits(d.maxAnisotropy) && compareEnable == d.compareEnable && compareOp == d.compareOp
                && Float.floatToIntBits(minLod) == Float.floatToIntBits(d.minLod) && Float.floatToIntBits(maxLod) == Float.floatToIntBits(d.maxLod)
                && borderColor == d.borderColor && nonSeamless == d.nonSeamless;
        }

        @Override
        public int hashCode() {
            int h = magFilter | minFilter << 1 | mipmapMode << 2 | addressU << 3 | addressV << 6 | addressW << 9 | compareOp << 12 | (compareEnable ? 1 << 16 : 0) | (nonSeamless ? 1 << 17 : 0);
            h = 31 * h + Float.floatToIntBits(mipLodBias);
            h = 31 * h + Float.floatToIntBits(maxAnisotropy);
            h = 31 * h + Float.floatToIntBits(minLod);
            h = 31 * h + Float.floatToIntBits(maxLod);
            return 31 * h + borderColor;
        }
    }

    public static final float BASE_LEVEL_ONLY_MAX_LOD = 0.25f;

    private static final int[] FLOAT_BORDERS = {VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK, VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK, VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE};
    private static final int[] INTEGER_BORDERS = {VK10.VK_BORDER_COLOR_INT_OPAQUE_BLACK, VK10.VK_BORDER_COLOR_INT_TRANSPARENT_BLACK, VK10.VK_BORDER_COLOR_INT_OPAQUE_WHITE};

    private final Limits limits;

    public SamplerMapping(Limits limits) {
        this.limits = limits;
    }

    public float maxAnisotropy() {
        return limits.maxAnisotropy();
    }

    public void map(SamplerState s, boolean seamless, boolean shadow, int target, FormatInfo format, int aspect, int viewSwizzle, Desc out) {
        final boolean mipmapped = isMipmapped(s.minFilter);
        boolean minLinear = s.minFilter == GL11.GL_LINEAR || s.minFilter == GL11.GL_LINEAR_MIPMAP_NEAREST || s.minFilter == GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean mipLinear = s.minFilter == GL11.GL_NEAREST_MIPMAP_LINEAR || s.minFilter == GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean magLinear = s.magFilter == GL11.GL_LINEAR;
        final int compareOp = GlToVk.compareOp(s.compareFunc);
        final boolean compare = shadow && aspect == VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        int u = address(s.wrapS);
        int v = address(s.wrapT);
        int w = address(s.wrapR);
        final int axes;
        boolean cube = false;
        switch (target) {
            case GL11.GL_TEXTURE_1D, GL30.GL_TEXTURE_1D_ARRAY -> axes = 1;
            case GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_2D_ARRAY, GL31.GL_TEXTURE_RECTANGLE -> axes = 2;
            case GL12.GL_TEXTURE_3D -> axes = 3;
            case GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> {
                axes = 2;
                cube = true;
            }
            default -> throw new IllegalArgumentException("No sampler for texture target 0x" + Integer.toHexString(target));
        }

        final boolean integer = aspect == VK10.VK_IMAGE_ASPECT_STENCIL_BIT || format.isInteger();
        final boolean unfilterable = !integer && !shadow && !format.filterable() && (minLinear || magLinear || mipLinear);
        if (unfilterable) Approximation.LINEAR_FILTER.report();
        if (integer || unfilterable) minLinear = magLinear = mipLinear = false;
        final float anisotropy = integer ? 1.0f : Math.clamp(orElse(s.maxAnisotropy, 1.0f), 1.0f, limits.maxAnisotropy());
        float bias = Math.clamp(roundedLod(orElse(s.lodBias, 0.0f)), -limits.maxLodBias(), limits.maxLodBias());
        final float highest = mipmapped ? VK10.VK_LOD_CLAMP_NONE : BASE_LEVEL_ONLY_MAX_LOD;
        final float minLod = Math.clamp(roundedLod(orElse(s.minLod, 0.0f)), 0.0f, highest);
        final float maxLod = Math.clamp(roundedLod(orElse(s.maxLod, highest)), minLod, highest);

        final boolean nonSeamless = cube && !seamless && limits.nonSeamlessCubeMap();
        if (cube && !seamless && !nonSeamless && (minLinear || magLinear)) Approximation.CUBE_MAP_EDGES.report();
        if (cube && !nonSeamless) u = v = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        if (axes < 2) v = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        if (axes < 3) w = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        if (u < 0 || v < 0 || w < 0) {
            Approximation.MIRROR_CLAMP.report();
            final int mirrored = VK10.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            if (u < 0) u = mirrored;
            if (v < 0) v = mirrored;
            if (w < 0) w = mirrored;
        }

        if (bias != 0.0f && !limits.mipLodBias()) {
            Approximation.LOD_BIAS.report();
            bias = 0.0f;
        }

        out.magFilter = magLinear ? VK10.VK_FILTER_LINEAR : VK10.VK_FILTER_NEAREST;
        out.minFilter = minLinear ? VK10.VK_FILTER_LINEAR : VK10.VK_FILTER_NEAREST;
        out.mipmapMode = mipLinear ? VK10.VK_SAMPLER_MIPMAP_MODE_LINEAR : VK10.VK_SAMPLER_MIPMAP_MODE_NEAREST;
        out.addressU = u;
        out.addressV = v;
        out.addressW = w;
        out.mipLodBias = bias + 0.0f;
        out.maxAnisotropy = anisotropy;
        out.compareEnable = compare;
        out.compareOp = compare ? compareOp : VK10.VK_COMPARE_OP_NEVER;
        out.minLod = minLod + 0.0f;
        out.maxLod = maxLod + 0.0f;
        out.borderColor = VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK;
        out.nonSeamless = nonSeamless;

        final int border = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
        if (u == border || v == border || w == border) border(s, format, aspect, integer, compare, viewSwizzle, out);
    }

    private static float roundedLod(float lod) {
        return Math.round(lod * 256.0f) / 256.0f;
    }

    private static float orElse(float value, float fallback) {
        return Float.isNaN(value) ? fallback : value;
    }

    private static void border(SamplerState s, FormatInfo format, int aspect, boolean integer, boolean compare, int viewSwizzle, Desc out) {
        double nearest = Double.POSITIVE_INFINITY;
        for (int color : integer ? INTEGER_BORDERS : FLOAT_BORDERS) {
            final int rgb = color == VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE || color == VK10.VK_BORDER_COLOR_INT_OPAQUE_WHITE ? 1 : 0;
            final int alpha = color == VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK || color == VK10.VK_BORDER_COLOR_INT_TRANSPARENT_BLACK ? 0 : 1;
            double distance = 0;
            for (int i = 0; i < (compare ? 1 : 4); i++) {
                final int channel = compare ? 0 : Swizzle.component(viewSwizzle, i) - VK10.VK_COMPONENT_SWIZZLE_R;
                final int source = channel < 0 ? -1 : borderSource(format, aspect, channel);
                if (source < 0) continue;
                final double wanted = integer ? (int) s.borderFloats[source] : format.clamp(s.borderFloats[source]);
                final double read = wanted - (i == 3 ? alpha : rgb);
                final double stored = wanted - (channel == 3 ? alpha : rgb);
                distance += read * read + stored * stored;
            }
            if (distance < nearest) {
                nearest = distance;
                out.borderColor = color;
            }
        }
        if (nearest != 0) Approximation.BORDER_COLOR.report();
    }

    public static int borderSource(FormatInfo format, int aspect, int channel) {
        if (aspect != VK10.VK_IMAGE_ASPECT_COLOR_BIT) return channel == 0 ? 0 : -1;
        final int source = format.heldChannel(channel);
        return source < FormatInfo.HELD_ZERO ? source : -1;
    }

    public static boolean isMipmapped(int minFilter) {
        return switch (minFilter) {
            case GL11.GL_NEAREST, GL11.GL_LINEAR -> false;
            case GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.GL_LINEAR_MIPMAP_NEAREST, GL11.GL_NEAREST_MIPMAP_LINEAR, GL11.GL_LINEAR_MIPMAP_LINEAR -> true;
            default -> throw new IllegalArgumentException("Unknown GL min filter: 0x" + Integer.toHexString(minFilter));
        };
    }

    private int address(int wrap) {
        return switch (wrap) {
            case GL11.GL_REPEAT -> VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT;
            case GL14.GL_MIRRORED_REPEAT -> VK10.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            case GL12.GL_CLAMP_TO_EDGE -> VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            case GL13.GL_CLAMP_TO_BORDER -> VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
            case GL44.GL_MIRROR_CLAMP_TO_EDGE -> limits.mirrorClampToEdge() ? VK12.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE : -1;
            default -> throw new IllegalArgumentException("Unknown GL wrap mode: 0x" + Integer.toHexString(wrap));
        };
    }
}
