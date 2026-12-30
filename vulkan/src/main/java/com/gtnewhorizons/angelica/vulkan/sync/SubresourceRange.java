package com.gtnewhorizons.angelica.vulkan.sync;

public record SubresourceRange(int baseLevel, int levelCount, int baseLayer, int layerCount) {

    public SubresourceRange {
        if (baseLevel < 0 || levelCount < 1 || baseLayer < 0 || layerCount < 1) {
            throw new IllegalArgumentException("subresource range " + baseLevel + "+" + levelCount + ", " + baseLayer + "+" + layerCount);
        }
    }

    public static SubresourceRange level(TrackedImage image, int level) {
        return new SubresourceRange(level, 1, 0, image.layers());
    }

    public static SubresourceRange of(int level, int baseLayer, int layerCount) {
        return new SubresourceRange(level, 1, baseLayer, layerCount);
    }

    public int endLevel() {
        return baseLevel + levelCount;
    }

    public int endLayer() {
        return baseLayer + layerCount;
    }

    public boolean overlaps(SubresourceRange other) {
        return baseLevel < other.endLevel() && other.baseLevel < endLevel() && baseLayer < other.endLayer() && other.baseLayer < endLayer();
    }
}
