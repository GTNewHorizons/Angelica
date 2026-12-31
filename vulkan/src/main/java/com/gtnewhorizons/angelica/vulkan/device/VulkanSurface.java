package com.gtnewhorizons.angelica.vulkan.device;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.function.IntPredicate;

@Accessors(fluent = true)
public final class VulkanSurface {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final int[] FORMAT_PREFERENCE = {VK10.VK_FORMAT_B8G8R8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM};

    private final VulkanInstance instance;
    @Getter private final long handle;
    @Getter private final int format;
    private final int[] presentModes;

    private VulkanSurface(VulkanInstance instance, long handle, int format, int[] presentModes) {
        this.instance = instance;
        this.handle = handle;
        this.format = format;
        this.presentModes = presentModes;
    }

    public boolean supportsPresentMode(int mode) {
        for (int supported : presentModes) {
            if (supported == mode) return true;
        }
        return false;
    }

    public static VulkanSurface create(VulkanInstance instance, VkPhysicalDevice physicalDevice, int graphicsFamily, long window) {
        // SDL would convert a GL window in place and unload GL
        if ((SDLVideo.SDL_GetWindowFlags(window) & SDLVideo.SDL_WINDOW_VULKAN) == 0) {
            throw new VulkanUnavailableException("the window has no Vulkan surface: it was not created with SDL_WINDOW_VULKAN");
        }
        final long handle;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer pSurface = stack.mallocLong(1);
            if (!SDLVulkan.SDL_Vulkan_CreateSurface(window, instance.handle(), null, pSurface)) {
                throw new VulkanUnavailableException("the window has no Vulkan surface: SDL_Vulkan_CreateSurface failed: " + SDLError.SDL_GetError());
            }
            handle = pSurface.get(0);
        }
        VulkanSurface surface = null;
        try {
            surface = query(instance, physicalDevice, graphicsFamily, handle);
            return surface;
        } finally {
            if (surface == null) KHRSurface.vkDestroySurfaceKHR(instance.handle(), handle, null);
        }
    }

    private static VulkanSurface query(VulkanInstance instance, VkPhysicalDevice physicalDevice, int graphicsFamily, long surface) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer supported = stack.mallocInt(1);
            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR(physicalDevice, graphicsFamily, surface, supported), "vkGetPhysicalDeviceSurfaceSupportKHR");
            if (supported.get(0) != VK10.VK_TRUE) throw new VulkanUnavailableException("queue family " + graphicsFamily + " cannot present to the window");

            final VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(stack);
            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice, surface, caps), "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
            if ((caps.supportedUsageFlags() & VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0) {
                throw new VulkanUnavailableException("the window's images cannot be copied to (supported usage 0x" + Integer.toHexString(caps.supportedUsageFlags()) + ")");
            }

            final IntBuffer count = stack.mallocInt(1);
            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, count, null), "vkGetPhysicalDeviceSurfaceFormatsKHR");
            final VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.malloc(count.get(0), stack);
            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, count, formats), "vkGetPhysicalDeviceSurfaceFormatsKHR");
            formats.limit(count.get(0));
            final VkFormatProperties properties = VkFormatProperties.calloc(stack);
            final int format = pickFormat(formats, candidate -> {
                VK10.vkGetPhysicalDeviceFormatProperties(physicalDevice, candidate, properties);
                return (properties.optimalTilingFeatures() & VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT) != 0;
            });
            if (format == VK10.VK_FORMAT_UNDEFINED) throw new VulkanUnavailableException("the window takes no 8-bit RGBA or BGRA format that can be blitted to");

            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, count, null), "vkGetPhysicalDeviceSurfacePresentModesKHR");
            final IntBuffer modes = stack.mallocInt(count.get(0));
            Vk.check(KHRSurface.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, count, modes), "vkGetPhysicalDeviceSurfacePresentModesKHR");
            final int[] presentModes = new int[count.get(0)];
            modes.get(presentModes);

            LOG.info("Vulkan surface: VkFormat {}, present modes {}, min {} max {} images", format, Arrays.toString(presentModes), caps.minImageCount(), caps.maxImageCount());
            return new VulkanSurface(instance, surface, format, presentModes);
        }
    }

    static int pickFormat(VkSurfaceFormatKHR.Buffer formats, IntPredicate blitDestination) {
        for (int wanted : FORMAT_PREFERENCE) {
            for (VkSurfaceFormatKHR f : formats) {
                if (f.format() == wanted && f.colorSpace() == KHRSurface.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR && blitDestination.test(wanted)) return wanted;
            }
        }
        return VK10.VK_FORMAT_UNDEFINED;
    }

    public void destroy() {
        KHRSurface.vkDestroySurfaceKHR(instance.handle(), handle, null);
    }
}
