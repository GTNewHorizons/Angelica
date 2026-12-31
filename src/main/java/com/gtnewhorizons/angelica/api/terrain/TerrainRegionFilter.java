package com.gtnewhorizons.angelica.api.terrain;

@FunctionalInterface
public interface TerrainRegionFilter {
    /** World block coordinates of the region's lower corner. False skips the entire draw batch. */
    boolean isVisible(int originX, int originY, int originZ);
}
