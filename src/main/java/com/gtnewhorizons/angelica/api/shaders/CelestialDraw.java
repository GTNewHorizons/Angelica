package com.gtnewhorizons.angelica.api.shaders;

import com.prupe.mcpatcher.sky.SkyRenderer;
import net.minecraft.util.ResourceLocation;

@FunctionalInterface
public interface CelestialDraw {
    /** Called after Better Skies selects the texture and blend state. */
    void setup(ResourceLocation requested, ResourceLocation rendered, float strength);

    static CelestialDraw set(CelestialDraw listener) {
        return SkyRenderer.setCelestialDraw(listener);
    }
}
