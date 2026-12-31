package com.gtnewhorizons.angelica.api.shaders;

import com.prupe.mcpatcher.sky.SkyRenderer;
import net.minecraft.util.ResourceLocation;

@FunctionalInterface
public interface SkyLayerFilter {
    /** Evaluated when loading sky resources. Excludes sun and moon textures. */
    boolean include(ResourceLocation properties, ResourceLocation texture, String source, String textureName, String resource);

    static SkyLayerFilter set(SkyLayerFilter filter) {
        return SkyRenderer.setLayerFilter(filter);
    }
}
