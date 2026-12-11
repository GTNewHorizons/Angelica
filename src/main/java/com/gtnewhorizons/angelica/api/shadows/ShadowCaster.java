package com.gtnewhorizons.angelica.api.shadows;

/** Draws extra geometry into the shaderpack shadow map. Register with {@link ShadowCasters#register}. */
@FunctionalInterface
public interface ShadowCaster {

    /**
     * Once per stage per shadow pass, camera relative, with the shadow modelview and program bound and face culling
     * off. Restore any GL state you change.
     *
     * @param stage {@link ShadowStage#TRANSLUCENT} draws with the pack's translucent shadow program, so it tints light
     */
    void renderShadow(ShadowStage stage, double cameraX, double cameraY, double cameraZ, float partialTicks);
}
