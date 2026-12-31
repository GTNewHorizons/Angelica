package com.gtnewhorizons.angelica.vulkan.device;

import org.lwjgl.system.APIUtil;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;

import java.util.Map;

public final class Vk {

    private static final class Errors {
        static final Map<Integer, String> NAMES = APIUtil.apiClassTokens((field, _) -> field.getName().startsWith("VK_ERROR_"), null, VK10.class, VK11.class, VK12.class, KHRSurface.class, KHRSwapchain.class);
    }

    private Vk() {}

    public static int check(int result, String what) {
        if (result >= VK10.VK_SUCCESS) return result;
        if (result == VK10.VK_ERROR_DEVICE_LOST) throw DeviceLossReporter.report(what);
        throw new VulkanException(what, result);
    }

    public static boolean isOutOfMemory(int result) {
        return result == VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY || result == VK10.VK_ERROR_OUT_OF_HOST_MEMORY;
    }

    static String describe(int result) {
        return Errors.NAMES.getOrDefault(result, "VkResult") + " (" + result + ")";
    }
}
