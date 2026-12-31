package com.gtnewhorizons.angelica.api.terrain;

import com.gtnewhorizons.angelica.client.rendering.AngelicaFogService;

public interface TerrainFog {
    default float start(float value) { return value; }
    default float end(float value) { return value; }

    /** Modify the supplied RGBA values in place. Do not retain the array. */
    default void color(float[] rgba) {}

    static TerrainFog set(TerrainFog fog) {
        return AngelicaFogService.setFog(fog);
    }
}
