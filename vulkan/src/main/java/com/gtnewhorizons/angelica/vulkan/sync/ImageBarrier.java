package com.gtnewhorizons.angelica.vulkan.sync;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageSubresourceRange;

final class ImageBarrier {

    private TrackedImage image;
    private int baseLevel;
    private int levelCount;
    private int baseLayer;
    private int layerCount;
    private ImageUse from;
    private ImageUse to;

    void set(TrackedImage image, int baseLevel, int levelCount, int baseLayer, int layerCount, ImageUse from, ImageUse to) {
        this.image = image;
        this.baseLevel = baseLevel;
        this.levelCount = levelCount;
        this.baseLayer = baseLayer;
        this.layerCount = layerCount;
        this.from = from;
        this.to = to;
    }

    void retarget(ImageUse newTo) {
        this.to = newTo;
    }

    void release() {
        image = null;
    }

    boolean overlaps(TrackedImage other, int level, int levels, int layer, int layers) {
        return image == other && baseLevel < level + levels && level < baseLevel + levelCount && baseLayer < layer + layers && layer < baseLayer + layerCount;
    }

    boolean sameRange(int level, int levels, int layer, int layers) {
        return baseLevel == level && levelCount == levels && baseLayer == layer && layerCount == layers;
    }

    void fill(long zeroed) {
        VkImageMemoryBarrier2.nsType(zeroed, VK13.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2);
        VkImageMemoryBarrier2.nsrcStageMask(zeroed, from.stages());
        VkImageMemoryBarrier2.nsrcAccessMask(zeroed, from.access() & ImageUse.WRITE_ACCESS);
        VkImageMemoryBarrier2.ndstStageMask(zeroed, to.stages());
        VkImageMemoryBarrier2.ndstAccessMask(zeroed, to.access());
        VkImageMemoryBarrier2.noldLayout(zeroed, from.layout());
        VkImageMemoryBarrier2.nnewLayout(zeroed, to.layout());
        VkImageMemoryBarrier2.nsrcQueueFamilyIndex(zeroed, VK10.VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.ndstQueueFamilyIndex(zeroed, VK10.VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.nimage(zeroed, image.handle());
        final long range = zeroed + VkImageMemoryBarrier2.SUBRESOURCERANGE;
        VkImageSubresourceRange.naspectMask(range, image.aspectMask());
        VkImageSubresourceRange.nbaseMipLevel(range, baseLevel);
        VkImageSubresourceRange.nlevelCount(range, levelCount);
        VkImageSubresourceRange.nbaseArrayLayer(range, baseLayer);
        VkImageSubresourceRange.nlayerCount(range, layerCount);
    }

    @Override
    public String toString() {
        return image + " levels " + baseLevel + "+" + levelCount + " layers " + baseLayer + "+" + layerCount + " " + from + " -> " + to;
    }
}
