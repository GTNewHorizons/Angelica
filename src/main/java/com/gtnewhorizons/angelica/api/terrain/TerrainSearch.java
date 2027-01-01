package com.gtnewhorizons.angelica.api.terrain;

import org.joml.Vector3i;
import org.joml.Vector3ic;

/** Section search root for a detached camera. Leaves the camera transform and sort origin alone. */
public final class TerrainSearch {
    private static TerrainSearch current;
    private final Vector3ic origin;
    private final int radius;

    /** Section coordinates and minimum window radius. Disables camera-distance clipping inside the lattice. */
    public TerrainSearch(int x, int y, int z, int radius) {
        if (radius < 0) throw new IllegalArgumentException("Negative search radius");
        this.origin = new Vector3i(x, y, z);
        this.radius = radius;
    }

    /** Set before viewport creation. Pass null to follow the camera. */
    public static TerrainSearch set(TerrainSearch search) {
        TerrainRendering.requireRenderThread();
        final TerrainSearch previous = current;
        if (previous == search) return previous;
        current = search;
        TerrainRendering.invalidateVisibility();
        return previous;
    }

    public static TerrainSearch current() { return current; }
    public Vector3ic origin() { return origin; }
    public int radius() { return radius; }
}
