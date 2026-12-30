package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.vulkan.VK10;

final class Completeness {

    private static final int BASE = 1;
    private static final int MIPMAP = 2;
    private static final int KNOWN = 4;

    private Completeness() {}

    static boolean complete(TextureObject t, SamplerState s) {
        if (t.target == GL31.GL_TEXTURE_BUFFER) return true;
        final int levels = completeLevels(t);
        if (levels == 0) return false;
        final Level base = t.level(0, t.baseLevel);
        if (base == null) return false;
        final FormatInfo format = base.format();
        if ((format.isInteger() || Samplers.aspect(t, format) == VK10.VK_IMAGE_ASPECT_STENCIL_BIT) && filtersLinearly(s)) return false;
        return (levels & (SamplerMapping.isMipmapped(s.minFilter) ? MIPMAP : BASE)) != 0;
    }

    static boolean filtersLinearly(SamplerState s) {
        return s.magFilter == GL11.GL_LINEAR || s.minFilter != GL11.GL_NEAREST && s.minFilter != GL11.GL_NEAREST_MIPMAP_NEAREST;
    }

    static int usableKinds(TextureObject t, SamplerState s) {
        if (!complete(t, s)) return 0;
        final Level base = t.level(0, t.baseLevel);
        if (base == null) return 0;
        final FormatInfo format = base.format();
        final int aspect = Samplers.aspect(t, format);
        if (aspect == VK10.VK_IMAGE_ASPECT_DEPTH_BIT) return bit(Sampled.FLOAT) | bit(Sampled.SHADOW);
        if (aspect == VK10.VK_IMAGE_ASPECT_STENCIL_BIT) return bit(Sampled.UINT);
        if (!format.isInteger()) return bit(Sampled.FLOAT);
        return bit(format.numeric() == FormatInfo.NumericType.SINT ? Sampled.INT : Sampled.UINT);
    }

    static int bit(Sampled sampled) {
        return 1 << sampled.ordinal();
    }

    static int lastLevel(TextureObject t) {
        final Level base = t.level(0, t.baseLevel);
        if (base == null || !mipmapComplete(t)) return t.baseLevel;
        if (t.immutableLevels != 0) return Math.max(t.baseLevel, Math.min(t.maxLevel, t.immutableLevels - 1));
        return chainEnd(t, base);
    }

    static boolean mipmapComplete(TextureObject t) {
        return (completeLevels(t) & MIPMAP) != 0;
    }

    static boolean isCube(int target) {
        return target == GL13.GL_TEXTURE_CUBE_MAP || target == GL40.GL_TEXTURE_CUBE_MAP_ARRAY;
    }

    private static int chainEnd(TextureObject t, Level base) {
        final int full = t.baseLevel + TextureObject.fullChain(t.target, base.width(), base.height(), base.depth()) - 1;
        return Math.min(Math.min(t.maxLevel, full), TextureObject.MAX_LEVELS - 1);
    }

    private static int completeLevels(TextureObject t) {
        final long known = t.completeness;
        if ((known & KNOWN) != 0 && (int) (known >>> 32) == t.levelStamp) return (int) known & (BASE | MIPMAP);
        synchronized (t) {
            final int stamp = t.levelStamp;
            final int levels = testLevels(t);
            t.completeness = (long) stamp << 32 | KNOWN | levels;
            return levels;
        }
    }

    private static int testLevels(TextureObject t) {
        final int baseLevel = t.baseLevel;
        final ImageVersion image = t.chainImage();
        final Level base = t.level(0, baseLevel);
        if (base == null || image == null || base.image() != image) return 0;
        for (int face = 1; face < t.faces(); face++) {
            if (!matches(t.level(face, baseLevel), image, base)) return 0;
        }
        if (t.maxLevel < baseLevel) return BASE;
        if (t.immutableLevels != 0) return BASE | MIPMAP;
        final int last = chainEnd(t, base);
        for (int level = baseLevel + 1; level <= last; level++) {
            for (int face = 0; face < t.faces(); face++) {
                if (!matches(t.level(face, level), image, base)) return BASE;
            }
        }
        return BASE | MIPMAP;
    }

    private static boolean matches(Level l, ImageVersion image, Level base) {
        return l != null && l.image() == image && l.internalFormat() == base.internalFormat();
    }
}
