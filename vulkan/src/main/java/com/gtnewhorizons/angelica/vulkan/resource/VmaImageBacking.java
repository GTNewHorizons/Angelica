package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageFormatProperties;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

import java.nio.LongBuffer;

final class VmaImageBacking implements ImageAllocator.Backing {

    private final VulkanDevice device;

    VmaImageBacking(VulkanDevice device) {
        this.device = device;
    }

    @Override
    public int formatFeatures(int vkFormat) {
        return FormatTable.optimalFeatures(device.handle().getPhysicalDevice(), vkFormat);
    }

    @Override
    public ImageAllocator.@Nullable Limits imageLimits(int format, int type, int usage, int flags) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageFormatProperties p = VkImageFormatProperties.calloc(stack);
            final int result = VK10.vkGetPhysicalDeviceImageFormatProperties(device.handle().getPhysicalDevice(), format, type, VK10.VK_IMAGE_TILING_OPTIMAL, usage, flags, p);
            if (result == VK10.VK_ERROR_FORMAT_NOT_SUPPORTED) return null;
            Vk.check(result, "vkGetPhysicalDeviceImageFormatProperties");
            return new ImageAllocator.Limits(p.maxExtent().width(), p.maxExtent().height(), p.maxExtent().depth(), p.maxMipLevels(), p.maxArrayLayers());
        }
    }

    @Override
    public int createImage(VkImageCreateInfo info, long[] out) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaAllocationCreateInfo create = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
            final LongBuffer image = stack.mallocLong(1);
            final PointerBuffer allocation = stack.mallocPointer(1);
            final int result = Vma.vmaCreateImage(device.allocator(), info, create, image, allocation, null);
            if (result != VK10.VK_SUCCESS) return result;
            out[0] = image.get(0);
            out[1] = allocation.get(0);
            return result;
        }
    }

    @Override
    public void destroyImage(long image, long allocation) {
        Vma.vmaDestroyImage(device.allocator(), image, allocation);
    }

    @Override
    public int createView(VkImageViewCreateInfo info, LongBuffer out) {
        return VK10.vkCreateImageView(device.handle(), info, null, out);
    }

    @Override
    public void destroyView(long view) {
        VK10.vkDestroyImageView(device.handle(), view, null);
    }
}
