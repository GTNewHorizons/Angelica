package com.gtnewhorizons.angelica.vulkan.sync;

import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
@Getter
public final class TrackedImage {

    private final long handle;
    private final int aspectMask;
    private final String name;
    private final int levels;
    private final int layers;
    private final SubresourceRange whole;

    public TrackedImage(long handle, int aspectMask, String name) {
        this(handle, aspectMask, name, 1, 1);
    }

    public TrackedImage(long handle, int aspectMask, String name, int levels, int layers) {
        if (levels < 1 || layers < 1) throw new IllegalArgumentException(name + ": " + levels + " levels, " + layers + " layers");
        this.handle = handle;
        this.aspectMask = aspectMask;
        this.name = name;
        this.levels = levels;
        this.layers = layers;
        this.whole = new SubresourceRange(0, levels, 0, layers);
    }

    public int subresources() {
        return levels * layers;
    }

    public int index(int level, int layer) {
        return level * layers + layer;
    }

    void check(SubresourceRange range) {
        if (range.endLevel() > levels || range.endLayer() > layers) throw new IllegalArgumentException(range + " of " + name + " with " + levels + " levels, " + layers + " layers");
    }

    @Override
    public String toString() {
        return name;
    }
}
