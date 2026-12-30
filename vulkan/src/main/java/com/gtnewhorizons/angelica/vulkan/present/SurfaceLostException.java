package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;

public final class SurfaceLostException extends RuntimeException {

    private SurfaceLostException(String operation) {
        super("The window's Vulkan surface was lost during " + operation);
    }

    static int check(int result, String operation) {
        if (result == KHRSurface.VK_ERROR_SURFACE_LOST_KHR) throw new SurfaceLostException(operation);
        return Vk.check(result, operation);
    }

    static void checkCreated(int result) {
        if (result == VK10.VK_ERROR_INITIALIZATION_FAILED || result == KHRSurface.VK_ERROR_NATIVE_WINDOW_IN_USE_KHR) throw new SurfaceLostException("vkCreateSwapchainKHR (VkResult " + result + ")");
        check(result, "vkCreateSwapchainKHR");
    }
}
