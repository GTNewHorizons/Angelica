package com.gtnewhorizons.angelica.api.shadows;

import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.shadows.ShadowRenderingState;

import java.util.Arrays;

/** {@link ShadowCaster} registry. Casters can be registered from any thread, they're called on the render thread. */
public final class ShadowCasters {

    private static final ShadowCaster[] NO_CASTERS = new ShadowCaster[0];
    // Copied on change so renderAll can loop without allocating
    private static volatile ShadowCaster[] casters = NO_CASTERS;

    private ShadowCasters() {}

    public static synchronized void register(ShadowCaster caster) {
        for (ShadowCaster existing : casters) {
            if (existing == caster) return;
        }
        final ShadowCaster[] next = Arrays.copyOf(casters, casters.length + 1);
        next[next.length - 1] = caster;
        casters = next;
    }

    public static synchronized void unregister(ShadowCaster caster) {
        final ShadowCaster[] old = casters;
        for (int i = 0; i < old.length; i++) {
            if (old[i] != caster) continue;
            final ShadowCaster[] next = new ShadowCaster[old.length - 1];
            System.arraycopy(old, 0, next, 0, i);
            System.arraycopy(old, i + 1, next, i, old.length - i - 1);
            casters = next.length == 0 ? NO_CASTERS : next;
            return;
        }
    }

    /** True while the shaderpack shadow pass is drawing, same as {@code IrisApi.isRenderingShadowPass} */
    public static boolean isRenderingShadows() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    /**
     * The pack's {@code shadowBlockEntities}. A caster drawing its own block entities should skip them when this is
     * false. Only valid during the shadow pass.
     */
    public static boolean shadowsBlockEntities() {
        return ShadowRenderer.BLOCK_ENTITIES;
    }

    /** True when the shadow pass draws light emitting block entities, even with {@link #shadowsBlockEntities} off */
    public static boolean shadowsLightBlockEntities() {
        return ShadowRenderer.LIGHT_BLOCK_ENTITIES;
    }

    public static boolean hasCasters() {
        return casters.length > 0;
    }

    /** Called by the shadow renderer */
    public static void renderAll(ShadowStage stage, double cameraX, double cameraY, double cameraZ,
        float partialTicks) {
        for (ShadowCaster caster : casters) caster.renderShadow(stage, cameraX, cameraY, cameraZ, partialTicks);
    }
}
