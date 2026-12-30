package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
public final class ImageVersion extends TrackedVersion implements Destroyable, ImageResult {

    private final ImageAllocator allocator;
    @Getter private final TrackedImage image;
    private final long allocation;
    @Getter private final FormatInfo format;
    @Getter private final int glTarget;
    @Getter private final int width;
    @Getter private final int height;
    @Getter private final int depth;
    @Getter private final int usage;
    @Getter private final int createFlags;
    private final ImageViewCache views = new ImageViewCache();
    private final SubresourceRange[] levelRanges;
    private final SubresourceRange[] layerRanges;

    ImageVersion(ImageAllocator allocator, TrackedImage image, long allocation, FormatInfo format, int glTarget, int width, int height, int depth, int usage, int createFlags) {
        this.allocator = allocator;
        this.image = image;
        this.allocation = allocation;
        this.format = format;
        this.glTarget = glTarget;
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.usage = usage;
        this.createFlags = createFlags;
        this.levelRanges = new SubresourceRange[image.levels()];
        this.layerRanges = new SubresourceRange[image.subresources()];
        for (int level = 0; level < image.levels(); level++) {
            levelRanges[level] = SubresourceRange.level(image, level);
            for (int layer = 0; layer < image.layers(); layer++) {
                layerRanges[image.index(level, layer)] = SubresourceRange.of(level, layer, 1);
            }
        }
    }

    public long handle() {
        return image.handle();
    }

    public int levels() {
        return image.levels();
    }

    public int layers() {
        return image.layers();
    }

    public int levelWidth(int level) {
        return TextureInfo.mipLevelSize(width, level);
    }

    public int levelHeight(int level) {
        return TextureInfo.mipLevelSize(height, level);
    }

    public int levelDepth(int level) {
        return TextureInfo.mipLevelSize(depth, level);
    }

    public SubresourceRange levelRange(int level) {
        return levelRanges[level];
    }

    public SubresourceRange layerRange(int level, int layer) {
        return layerRanges[image.index(level, layer)];
    }

    public SubresourceRange range(int level, int layer, int count) {
        if (count == image.layers()) return levelRanges[level];
        return count == 1 ? layerRange(level, layer) : SubresourceRange.of(level, layer, count);
    }

    public long view(int viewType, int vkFormat, int aspectMask, int baseLevel, int levelCount, int baseLayer, int layerCount, int swizzle) {
        return views.get(allocator, this, viewType, vkFormat, aspectMask, baseLevel, levelCount, baseLayer, layerCount, swizzle);
    }

    @Override
    public void destroy() {
        views.destroy(allocator);
        allocator.destroy(this, allocation);
    }

    @Override
    public String toString() {
        return image.name();
    }
}
