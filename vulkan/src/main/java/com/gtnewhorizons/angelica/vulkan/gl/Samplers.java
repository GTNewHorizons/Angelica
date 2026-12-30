package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.vulkan.VK10;

import java.util.concurrent.atomic.AtomicInteger;

final class Samplers {

    @Accessors(fluent = true)
    static final class Binding {
        private boolean filled;
        @Getter(AccessLevel.PACKAGE) private int textureStamp;
        @Getter(AccessLevel.PACKAGE) private int parameterStamp;
        private int samplerStamp;
        private boolean seamless;
        private int usableKinds;
        @Getter(AccessLevel.PACKAGE) private long sampler;
        @Getter(AccessLevel.PACKAGE) private int aspect;
        @Getter(AccessLevel.PACKAGE) private int swizzle;
        @Getter(AccessLevel.PACKAGE) private int baseLevel;
        @Getter(AccessLevel.PACKAGE) private int lastLevel;

        boolean usable(Sampled sampled) {
            return (usableKinds & Completeness.bit(sampled)) != 0;
        }

        int lastLevel(boolean anotherLevelAttached) {
            return anotherLevelAttached ? baseLevel : lastLevel;
        }
    }

    private static final class SamplerObject {
        final SamplerState state = new SamplerState();
        volatile int stamp;

        SamplerObject(int stamp) {
            this.stamp = stamp;
        }
    }

    private final VulkanSession session;
    private final NameTable<SamplerObject> names = new NameTable<>();
    private final AtomicInteger stamps = new AtomicInteger();

    Samplers(VulkanSession session) {
        this.session = session;
    }

    int stamp(int samplerName) {
        final SamplerObject sampler = names.get(samplerName);
        return sampler == null ? 0 : sampler.stamp;
    }

    static int aspect(TextureObject t, FormatInfo format) {
        if (format.isColor()) return VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        return format.hasStencil() && (!format.hasDepth() || t.depthStencilMode == GL11.GL_STENCIL_INDEX) ? VK10.VK_IMAGE_ASPECT_STENCIL_BIT : VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
    }

    static int viewSwizzle(TextureObject t, FormatInfo format, boolean shadow) {
        return shadow ? format.viewSwizzle() : Swizzle.compose(format.viewSwizzle(), t.swizzle[0], t.swizzle[1], t.swizzle[2], t.swizzle[3]);
    }

    int changeCount() {
        return stamps.get();
    }

    boolean update(Binding b, RecorderState r, TextureObject t, int samplerName, boolean shadow, boolean seamlessCubes) {
        final int samplerStamp = stamp(samplerName);
        final boolean seamless = seamlessCubes && Completeness.isCube(t.target);
        if (b.filled && b.textureStamp == t.levelStamp && b.parameterStamp == t.parameterStamp && b.samplerStamp == samplerStamp && b.seamless == seamless) return false;
        b.filled = false;
        b.samplerStamp = samplerStamp;
        b.seamless = seamless;
        fill(b, r, t, names.get(samplerName), shadow);
        b.filled = true;
        return true;
    }

    private void fill(Binding b, RecorderState r, TextureObject t, @Nullable SamplerObject sampler, boolean shadow) {
        synchronized (t) {
            b.textureStamp = t.levelStamp;
            b.parameterStamp = t.parameterStamp;
            final SamplerState state = sampler == null ? t.sampler : sampler.state;
            b.usableKinds = Completeness.usableKinds(t, state);
            final Level base = t.level(0, t.baseLevel);
            final int shadowKind = Completeness.bit(Sampled.SHADOW);
            if (base == null || (b.usableKinds & (shadow ? shadowKind : ~shadowKind)) == 0) return;
            final FormatInfo format = base.format();
            b.aspect = aspect(t, format);
            b.swizzle = viewSwizzle(t, format, shadow);
            b.baseLevel = t.baseLevel;
            b.lastLevel = Completeness.lastLevel(t);
            session.samplerMapping.map(state, b.seamless, shadow, t.target, format, b.aspect, b.swizzle, r.samplerDesc);
            b.sampler = session.samplerCache.get(r.samplerDesc);
        }
    }

    int genSamplers() {
        final int name = names.gen();
        names.putIfAbsent(name, new SamplerObject(stamps.incrementAndGet()));
        return name;
    }

    void deleteSamplers(int sampler) {
        names.delete(sampler);
    }

    boolean isSampler(int sampler) {
        return names.get(sampler) != null;
    }

    void bindSampler(int unit, int sampler) {
        if (unit < 0 || unit >= session.limits.get(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, 0)) GlErrors.record(GL11.GL_INVALID_VALUE);
        else if (sampler != 0 && names.get(sampler) == null) GlErrors.record(GL11.GL_INVALID_OPERATION);
    }

    void samplerParameteri(int sampler, int pname, int param) {
        parameter(sampler, pname, param, param);
    }

    void samplerParameterf(int sampler, int pname, float param) {
        parameter(sampler, pname, (int) param, param);
    }

    private void parameter(int name, int pname, int asEnum, float asFloat) {
        if (!GLSMTextures.acceptTexParameter(GL11.GL_TEXTURE_2D, pname, asEnum)) return;
        final SamplerObject sampler = names.get(name);
        if (sampler == null) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        final int result;
        synchronized (sampler) {
            result = TextureParams.setSampler(sampler.state, pname, asEnum, asFloat, false, session.samplerMapping.maxAnisotropy());
            if (result == TextureParams.CHANGED) sampler.stamp = stamps.incrementAndGet();
        }
        if (result > 0) GlErrors.record(result);
    }
}
