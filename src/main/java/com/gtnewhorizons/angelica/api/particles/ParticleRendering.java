package com.gtnewhorizons.angelica.api.particles;

import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptorRegistry;
import com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.renderer.Tessellator;

import java.util.Arrays;

/**
 * Particle size and shader hooks. Scale sources can be added and removed from any thread and are called on the render
 * thread. Particle draws are render thread only.
 */
public final class ParticleRendering {

    private ParticleRendering() {}

    /** Size factor for a particle, 1 for unchanged */
    @FunctionalInterface
    public interface RenderScale {

        float of(EntityFX fx);
    }

    private static final RenderScale[] NO_SCALES = new RenderScale[0];
    // Copied on change so renderScale can loop without allocating, and a source can be removed while it runs
    private static volatile RenderScale[] renderScales = NO_SCALES;

    /**
     * Scales particles Angelica can size from their fields: classes that keep {@code EntityFX}'s own
     * {@code renderParticle}, plus the vanilla ones it knows (smoke, flame, digging and so on). Other classes with
     * their own {@code renderParticle} have to scale there. Every source sees every such particle and the factors
     * multiply, so return 1 for particles that aren't yours. A negative, NaN or infinite factor throws.
     */
    public static synchronized void addRenderScale(RenderScale source) {
        for (RenderScale existing : renderScales) {
            if (existing == source) return;
        }
        final RenderScale[] next = Arrays.copyOf(renderScales, renderScales.length + 1);
        next[next.length - 1] = source;
        renderScales = next;
    }

    /** The source can still be called once more after this returns, for a particle being scaled right now */
    public static synchronized void removeRenderScale(RenderScale source) {
        final RenderScale[] old = renderScales;
        for (int i = 0; i < old.length; i++) {
            if (old[i] != source) continue;
            final RenderScale[] next = new RenderScale[old.length - 1];
            System.arraycopy(old, 0, next, 0, i);
            System.arraycopy(old, i + 1, next, i, old.length - i - 1);
            renderScales = next.length == 0 ? NO_SCALES : next;
            return;
        }
    }

    public static boolean hasRenderScales() {
        return renderScales.length > 0;
    }

    /** Product of every {@link #addRenderScale} source for this particle */
    public static float renderScale(EntityFX fx) {
        final RenderScale[] sources = renderScales;
        if (sources.length == 0) return 1;
        float scale = 1;
        for (RenderScale source : sources) {
            final float factor = source.of(fx);
            // Negative flips the quad and NaN or infinity lose it
            if (!(factor >= 0 && factor < Float.POSITIVE_INFINITY)) {
                throw new IllegalStateException("Particle render scale " + source + " gave " + factor + " for " + fx);
            }
            scale *= factor;
        }
        return scale;
    }

    /**
     * Binds the pack's particle program for particles drawn outside the effect renderer. Nests, pass the token to
     * {@link #endParticleDraw} in a finally block, innermost first. No-op without a shaderpack.
     */
    public static int beginParticleDraw() {
        requireRenderThread();
        return GbufferPrograms.beginParticles();
    }

    public static void endParticleDraw(int token) {
        requireRenderThread();
        if (token != GbufferPrograms.getParticleDepth() - 1) {
            throw new IllegalStateException("endParticleDraw for token " + token + " isn't the innermost open particle draw");
        }
        GbufferPrograms.endParticles(token);
    }

    private static void requireRenderThread() {
        if (!TessellatorManager.isOnMainThread()) {
            throw new IllegalStateException("Angelica's particle API is render thread only");
        }
    }

    @FunctionalInterface
    public interface Center {
        void set(double x, double y, double z);
    }

    @FunctionalInterface
    public interface Position {
        void interpolate(EntityFX particle, float ticks, Center center);
    }

    /** Register before the first descriptor lookup for this class. Null uses vanilla interpolation. */
    public static void registerBillboard(String className, Position position) {
        ParticleDescriptorRegistry.register(className, position == null ? ParticleDescriptorRegistry.VANILLA : (fx, ticks, out, state) -> {
            if (!ParticleDescriptorRegistry.VANILLA.describe(fx, ticks, out, state)) return false;
            position.interpolate(fx, ticks, out);
            return true;
        });
    }

    public static boolean requiresCapture(Class<?> type) {
        return ParticleDescriptorRegistry.forClass(type) == ParticleDescriptorRegistry.CAPTURE;
    }

    public static boolean renderParticle(EntityFX fx, Tessellator tess, float ticks,
        float x, float xz, float z, float yz, float xy) {
        return ParticleInstancer.renderParticle(fx, tess, ticks, x, xz, z, yz, xy);
    }

    public static void endLayer() {
        ParticleInstancer.endLayer();
    }
}
