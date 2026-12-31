package com.gtnewhorizons.angelica.api.shaders;

import com.prupe.mcpatcher.sky.SkyRenderer;

@FunctionalInterface
public interface SkyLayerListener {
    /** Runs after custom sky layers and before celestial bodies. */
    void afterLayers(float partialTicks);

    static SkyLayerListener set(SkyLayerListener listener) {
        return SkyRenderer.setLayerListener(listener);
    }

    static boolean isActive() {
        return SkyRenderer.active;
    }
}
