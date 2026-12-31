package com.gtnewhorizons.angelica.mixins.interfaces;

import com.gtnewhorizons.angelica.api.terrain.TerrainSearch;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Vector3ic;

public interface ViewportSearch {
    static Vector3ic origin(Viewport viewport, Vector3ic camera) {
        final TerrainSearch search = ((ViewportSearch) (Object) viewport).angelica$getSearch();
        return search == null ? camera : search.origin();
    }

    TerrainSearch angelica$getSearch();
}
