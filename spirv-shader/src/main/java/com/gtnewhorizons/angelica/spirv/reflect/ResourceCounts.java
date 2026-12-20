package com.gtnewhorizons.angelica.spirv.reflect;

public record ResourceCounts(int numSamplers, int numUBOs, int numStorageBuffers, int numStorageTextures) {
    public static final ResourceCounts EMPTY = new ResourceCounts(0, 0, 0, 0);
}
