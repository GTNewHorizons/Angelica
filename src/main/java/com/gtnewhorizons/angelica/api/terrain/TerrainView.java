package com.gtnewhorizons.angelica.api.terrain;

import java.util.Objects;

/**
 * Main terrain view for custom projections. Disabling culling bypasses face, frustum and
 * occlusion tests within render distance. Shader packs still control their own fog.
 */
public record TerrainView(boolean disableCulling, boolean disableFog) {
    public static final TerrainView DEFAULT = new TerrainView(false, false);
    private static TerrainView current = DEFAULT;

    public static TerrainView current() {
        return current;
    }

    /** Set before terrain setup on the render thread. Restore the returned view in finally. */
    public static TerrainView set(TerrainView view) {
        TerrainRendering.requireRenderThread();
        final TerrainView previous = current;
        current = Objects.requireNonNull(view);
        if (!previous.equals(view)) TerrainRendering.invalidateVisibility();
        return previous;
    }
}
