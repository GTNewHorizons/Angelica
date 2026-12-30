package com.gtnewhorizons.angelica.vulkan.resource;

public final class ImageRegion {

    public int level;
    public int baseLayer;
    public int layerCount;
    public int x;
    public int y;
    public int z;
    public int width;
    public int height;
    public int depth;
    public int aspects;
    public long offset;
    public long stencilOffset;
    public int rowLength;
    public int imageHeight;

    public ImageRegion set(int level, int baseLayer, int layerCount, int x, int y, int z, int width, int height, int depth, int aspects) {
        this.level = level;
        this.baseLayer = baseLayer;
        this.layerCount = layerCount;
        this.x = x;
        this.y = y;
        this.z = z;
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.aspects = aspects;
        offset = 0L;
        stencilOffset = 0L;
        rowLength = 0;
        imageHeight = 0;
        return this;
    }

    public long texels() {
        return (long) width * height * depth * layerCount;
    }
}
