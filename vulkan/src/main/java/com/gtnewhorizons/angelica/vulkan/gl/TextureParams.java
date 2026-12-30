package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.GlSizes;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

final class TextureParams {

    static final int CHANGED = 0;
    static final int UNCHANGED = -1;

    private static final double MAX_INT = Integer.MAX_VALUE;

    private final VulkanSession session;

    TextureParams(VulkanSession session) {
        this.session = session;
    }

    static int setSampler(SamplerState s, int pname, int asEnum, float asFloat, boolean rectangle, float maxAnisotropy) {
        switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> {
                if (s.minFilter == asEnum) return UNCHANGED;
                s.minFilter = asEnum;
            }
            case GL11.GL_TEXTURE_MAG_FILTER -> {
                if (s.magFilter == asEnum) return UNCHANGED;
                s.magFilter = asEnum;
            }
            case GL11.GL_TEXTURE_WRAP_S -> {
                if (s.wrapS == asEnum) return UNCHANGED;
                if (!isWrap(asEnum, rectangle)) return GL11.GL_INVALID_ENUM;
                s.wrapS = asEnum;
            }
            case GL11.GL_TEXTURE_WRAP_T -> {
                if (s.wrapT == asEnum) return UNCHANGED;
                if (!isWrap(asEnum, rectangle)) return GL11.GL_INVALID_ENUM;
                s.wrapT = asEnum;
            }
            case GL12.GL_TEXTURE_WRAP_R -> {
                if (s.wrapR == asEnum) return UNCHANGED;
                if (!isWrap(asEnum, rectangle)) return GL11.GL_INVALID_ENUM;
                s.wrapR = asEnum;
            }
            case GL14.GL_TEXTURE_COMPARE_MODE -> {
                if (s.compareMode == asEnum) return UNCHANGED;
                s.compareMode = asEnum;
            }
            case GL14.GL_TEXTURE_COMPARE_FUNC -> {
                if (s.compareFunc == asEnum) return UNCHANGED;
                s.compareFunc = asEnum;
            }
            case GL12.GL_TEXTURE_MIN_LOD -> {
                if (s.minLod == asFloat) return UNCHANGED;
                s.minLod = asFloat;
            }
            case GL12.GL_TEXTURE_MAX_LOD -> {
                if (s.maxLod == asFloat) return UNCHANGED;
                s.maxLod = asFloat;
            }
            case GL14.GL_TEXTURE_LOD_BIAS -> {
                if (s.lodBias == asFloat) return UNCHANGED;
                s.lodBias = asFloat;
            }
            case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> {
                if (s.maxAnisotropy == asFloat) return UNCHANGED;
                if (asFloat < 1.0f) return GL11.GL_INVALID_VALUE;
                s.maxAnisotropy = Math.min(asFloat, maxAnisotropy);
            }
            default -> {
                return GL11.GL_INVALID_ENUM;
            }
        }
        return CHANGED;
    }

    private static boolean isWrap(int wrap, boolean rectangle) {
        return switch (wrap) {
            case GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER -> true;
            case GL11.GL_REPEAT, GL14.GL_MIRRORED_REPEAT, GL44.GL_MIRROR_CLAMP_TO_EDGE -> !rectangle;
            default -> false;
        };
    }

    private static boolean isVectorParameter(int pname) {
        return pname == GL11.GL_TEXTURE_BORDER_COLOR || pname == GL33.GL_TEXTURE_SWIZZLE_RGBA;
    }

    private static boolean hasParameters(int target) {
        return target != GL31.GL_TEXTURE_BUFFER && TextureTargets.index(target) >= 0;
    }

    private @Nullable TextureObject bound(int target) {
        session.requireContext();
        if (hasParameters(target)) return session.textures.bound(GLStateManager.ctx(), target);
        GlErrors.record(GL11.GL_INVALID_ENUM);
        return null;
    }

    private @Nullable TextureObject named(int texture) {
        final TextureObject t = session.textures.get(texture);
        if (t != null && hasParameters(t.target)) return t;
        GlErrors.record(GL11.GL_INVALID_OPERATION);
        return null;
    }

    void texParameteri(int target, int pname, int param) {
        final TextureObject t = bound(target);
        if (t != null) scalar(t, pname, param, param);
    }

    void texParameterf(int target, int pname, float param) {
        final TextureObject t = bound(target);
        if (t != null) scalar(t, pname, rounded(param), param);
    }

    void texParameteriv(int target, int pname, IntBuffer params) {
        final TextureObject t = bound(target);
        if (t != null) vector(t, pname, params);
    }

    void texParameterfv(int target, int pname, FloatBuffer params) {
        final TextureObject t = bound(target);
        if (t != null) vector(t, pname, params);
    }

    void textureParameteri(int texture, int pname, int param) {
        final TextureObject t = named(texture);
        if (t != null) scalar(t, pname, param, param);
    }

    void textureParameterf(int texture, int pname, float param) {
        final TextureObject t = named(texture);
        if (t != null) scalar(t, pname, rounded(param), param);
    }

    void textureParameteriv(int texture, int pname, IntBuffer params) {
        final TextureObject t = named(texture);
        if (t != null) vector(t, pname, params);
    }

    private static int rounded(float param) {
        return (int) (param > 0 ? param + 0.5f : param - 0.5f);
    }

    private void scalar(TextureObject t, int pname, int asEnum, float asFloat) {
        if (isVectorParameter(pname)) GlErrors.record(GL11.GL_INVALID_ENUM);
        else set(t, pname, asEnum, asFloat);
    }

    private void vector(TextureObject t, int pname, IntBuffer params) {
        final int at = params.position();
        if (pname == GL11.GL_TEXTURE_BORDER_COLOR) {
            border(t, normalized(params.get(at)), normalized(params.get(at + 1)), normalized(params.get(at + 2)), normalized(params.get(at + 3)));
        } else if (pname == GL33.GL_TEXTURE_SWIZZLE_RGBA) {
            for (int i = 0; i < 4; i++) {
                if (!set(t, GL33.GL_TEXTURE_SWIZZLE_R + i, params.get(at + i), 0.0f)) return;
            }
        } else {
            set(t, pname, params.get(at), params.get(at));
        }
    }

    private void vector(TextureObject t, int pname, FloatBuffer params) {
        final int at = params.position();
        if (pname == GL11.GL_TEXTURE_BORDER_COLOR) {
            border(t, params.get(at), params.get(at + 1), params.get(at + 2), params.get(at + 3));
        } else if (pname == GL33.GL_TEXTURE_SWIZZLE_RGBA) {
            for (int i = 0; i < 4; i++) {
                if (!set(t, GL33.GL_TEXTURE_SWIZZLE_R + i, (int) params.get(at + i), 0.0f)) return;
            }
        } else {
            set(t, pname, (int) params.get(at), params.get(at));
        }
    }

    private static float normalized(int value) {
        return (float) Math.max(value / MAX_INT, -1.0);
    }

    private void border(TextureObject t, float r, float g, float b, float a) {
        synchronized (t) {
            final SamplerState s = t.sampler;
            if (same(s.borderFloats[0], r) && same(s.borderFloats[1], g) && same(s.borderFloats[2], b) && same(s.borderFloats[3], a)) return;
            s.border(r, g, b, a);
            t.parametersChanged();
        }
    }

    private static boolean same(float a, float b) {
        return Float.floatToIntBits(a) == Float.floatToIntBits(b);
    }

    private boolean set(TextureObject t, int pname, int asEnum, float asFloat) {
        final int result;
        synchronized (t) {
            result = apply(t, pname, asEnum, asFloat);
            if (result == CHANGED) {
                if (pname == GL12.GL_TEXTURE_BASE_LEVEL || pname == GL12.GL_TEXTURE_MAX_LEVEL) t.changed();
                else t.parametersChanged();
            }
        }
        if (result > 0) return GlErrors.reject(result);
        if (result == CHANGED && pname == GL12.GL_TEXTURE_BASE_LEVEL) {
            session.operation().textureUploads.settle(t);
            session.releaseWithoutContext();
        }
        return true;
    }

    private int apply(TextureObject t, int pname, int asEnum, float asFloat) {
        final boolean rectangle = t.target == GL31.GL_TEXTURE_RECTANGLE;
        switch (pname) {
            case GL12.GL_TEXTURE_BASE_LEVEL -> {
                if (t.baseLevel == asEnum) return UNCHANGED;
                if (rectangle && asEnum != 0) return GL11.GL_INVALID_OPERATION;
                if (asEnum < 0) return GL11.GL_INVALID_VALUE;
                t.baseLevel = t.immutableLevels != 0 ? Math.min(t.immutableLevels - 1, asEnum) : asEnum;
            }
            case GL12.GL_TEXTURE_MAX_LEVEL -> {
                if (t.maxLevel == asEnum) return UNCHANGED;
                if (asEnum < 0 || rectangle && asEnum > 0) return GL11.GL_INVALID_VALUE;
                t.maxLevel = t.immutableLevels != 0 ? Math.max(t.baseLevel, Math.min(asEnum, t.immutableLevels - 1)) : asEnum;
            }
            case GL33.GL_TEXTURE_SWIZZLE_R, GL33.GL_TEXTURE_SWIZZLE_G, GL33.GL_TEXTURE_SWIZZLE_B, GL33.GL_TEXTURE_SWIZZLE_A -> {
                final int component = pname - GL33.GL_TEXTURE_SWIZZLE_R;
                if (t.swizzle[component] == asEnum) return UNCHANGED;
                t.swizzle[component] = asEnum;
            }
            case GL43.GL_DEPTH_STENCIL_TEXTURE_MODE -> {
                if (t.depthStencilMode == asEnum) return UNCHANGED;
                t.depthStencilMode = asEnum;
            }
            default -> {
                return setSampler(t.sampler, pname, asEnum, asFloat, rectangle, session.samplerMapping.maxAnisotropy());
            }
        }
        return CHANGED;
    }

    int getTexParameteri(int target, int pname) {
        final TextureObject t = bound(target);
        return t == null ? 0 : parameterInt(t, pname);
    }

    float getTexParameterf(int target, int pname) {
        final TextureObject t = bound(target);
        return t == null ? 0.0f : parameterFloat(t, pname);
    }

    int getTextureParameteri(int texture, int pname) {
        final TextureObject t = named(texture);
        return t == null ? 0 : parameterInt(t, pname);
    }

    float getTextureParameterf(int texture, int pname) {
        final TextureObject t = named(texture);
        return t == null ? 0.0f : parameterFloat(t, pname);
    }

    private static int parameterInt(TextureObject t, int pname) {
        if (pname == GL11.GL_TEXTURE_BORDER_COLOR) return (int) (MAX_INT * Math.clamp(t.sampler.borderFloats[0], 0.0f, 1.0f));
        return Math.round(parameterFloat(t, pname));
    }

    private static float parameterFloat(TextureObject t, int pname) {
        final SamplerState s = t.sampler;
        synchronized (t) {
            return switch (pname) {
                case GL11.GL_TEXTURE_MIN_FILTER -> s.minFilter;
                case GL11.GL_TEXTURE_MAG_FILTER -> s.magFilter;
                case GL11.GL_TEXTURE_WRAP_S -> s.wrapS;
                case GL11.GL_TEXTURE_WRAP_T -> s.wrapT;
                case GL12.GL_TEXTURE_WRAP_R -> s.wrapR;
                case GL11.GL_TEXTURE_BORDER_COLOR -> s.borderFloats[0];
                case GL12.GL_TEXTURE_MIN_LOD -> s.minLod;
                case GL12.GL_TEXTURE_MAX_LOD -> s.maxLod;
                case GL14.GL_TEXTURE_LOD_BIAS -> s.lodBias;
                case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> s.maxAnisotropy;
                case GL14.GL_TEXTURE_COMPARE_MODE -> s.compareMode;
                case GL14.GL_TEXTURE_COMPARE_FUNC -> s.compareFunc;
                case GL12.GL_TEXTURE_BASE_LEVEL -> t.baseLevel;
                case GL12.GL_TEXTURE_MAX_LEVEL -> t.maxLevel;
                case GL33.GL_TEXTURE_SWIZZLE_R, GL33.GL_TEXTURE_SWIZZLE_G, GL33.GL_TEXTURE_SWIZZLE_B, GL33.GL_TEXTURE_SWIZZLE_A -> t.swizzle[pname - GL33.GL_TEXTURE_SWIZZLE_R];
                case GL33.GL_TEXTURE_SWIZZLE_RGBA -> t.swizzle[0];
                case GL43.GL_DEPTH_STENCIL_TEXTURE_MODE -> t.depthStencilMode;
                case GL42.GL_TEXTURE_IMMUTABLE_FORMAT -> t.immutableLevels != 0 ? 1 : 0;
                case GL43.GL_TEXTURE_IMMUTABLE_LEVELS -> t.immutableLevels;
                case GL42.GL_IMAGE_FORMAT_COMPATIBILITY_TYPE -> GL42.GL_IMAGE_FORMAT_COMPATIBILITY_BY_SIZE;
                case GL45.GL_TEXTURE_TARGET -> t.target;
                default -> {
                    GlErrors.record(GL11.GL_INVALID_ENUM);
                    yield 0;
                }
            };
        }
    }

    int getTexLevelParameteri(int target, int level, int pname) {
        session.requireContext();
        if (!isLevelTarget(target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return 0;
        }
        if (level < 0 || level >= session.textures.checks.maxLevels(target)) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return 0;
        }
        if (TextureTargets.isProxyTarget(target)) return proxyParameter(target, level, pname);
        final TextureObject t = session.textures.bound(GLStateManager.ctx(), TextureChecks.objectTarget(target));
        return levelParameter(t, TextureObject.faceOf(target), level, pname);
    }

    int getTextureLevelParameteri(int texture, int level, int pname) {
        final TextureObject t = named(texture);
        if (t == null) return 0;
        if (level < 0 || level >= session.textures.checks.maxLevels(t.target)) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return 0;
        }
        return levelParameter(t, 0, level, pname);
    }

    private static boolean isLevelTarget(int target) {
        return target != GL13.GL_TEXTURE_CUBE_MAP && (hasParameters(target) || TextureTargets.isProxyTarget(target) || TextureChecks.isFace(target));
    }

    private static int levelParameter(TextureObject t, int face, int level, int pname) {
        final Level l = t.level(face, level);
        if (l == null) return describe(pname, 0, 0, 0, GL11.GL_RGBA, null);
        return describe(pname, l.width(), l.height(), l.depth(), l.internalFormat(), l.format());
    }

    private int proxyParameter(int target, int level, int pname) {
        final ProxyTexture proxy = session.recorder().textureUploads.proxy;
        final int internalFormat = proxy.levelParameter(target, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        final FormatInfo format = session.formats.resolve(internalFormat);
        return describe(pname, proxy.levelParameter(target, level, GL11.GL_TEXTURE_WIDTH), proxy.levelParameter(target, level, GL11.GL_TEXTURE_HEIGHT), proxy.levelParameter(target, level, GL12.GL_TEXTURE_DEPTH), internalFormat, format);
    }

    private static int describe(int pname, int width, int height, int depth, int internalFormat, @Nullable FormatInfo format) {
        final GlSizes sizes = format == null ? null : format.sizes();
        final int componentType = format == null ? GL11.GL_NONE : format.glComponentType();
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> width;
            case GL11.GL_TEXTURE_HEIGHT -> height;
            case GL12.GL_TEXTURE_DEPTH -> depth;
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> TextureInfoCache.isGenericCompressedInternalFormat(internalFormat) ? PixelCodec.glBaseFormat(internalFormat) : internalFormat;
            case GL11.GL_TEXTURE_RED_SIZE -> sizes == null ? 0 : sizes.red();
            case GL11.GL_TEXTURE_GREEN_SIZE -> sizes == null ? 0 : sizes.green();
            case GL11.GL_TEXTURE_BLUE_SIZE -> sizes == null ? 0 : sizes.blue();
            case GL11.GL_TEXTURE_ALPHA_SIZE -> sizes == null ? 0 : sizes.alpha();
            case GL14.GL_TEXTURE_DEPTH_SIZE -> sizes == null ? 0 : sizes.depth();
            case GL30.GL_TEXTURE_STENCIL_SIZE -> sizes == null ? 0 : sizes.stencil();
            case GL30.GL_TEXTURE_SHARED_SIZE -> sizes == null ? 0 : sizes.sharedSize();
            case GL30.GL_TEXTURE_RED_TYPE -> sizes == null || sizes.red() == 0 ? GL11.GL_NONE : componentType;
            case GL30.GL_TEXTURE_GREEN_TYPE -> sizes == null || sizes.green() == 0 ? GL11.GL_NONE : componentType;
            case GL30.GL_TEXTURE_BLUE_TYPE -> sizes == null || sizes.blue() == 0 ? GL11.GL_NONE : componentType;
            case GL30.GL_TEXTURE_ALPHA_TYPE -> sizes == null || sizes.alpha() == 0 ? GL11.GL_NONE : componentType;
            case GL30.GL_TEXTURE_DEPTH_TYPE -> sizes == null || sizes.depth() == 0 ? GL11.GL_NONE : componentType;
            case GL13.GL_TEXTURE_COMPRESSED -> 0;
            default -> {
                GlErrors.record(GL11.GL_INVALID_ENUM);
                yield 0;
            }
        };
    }
}
