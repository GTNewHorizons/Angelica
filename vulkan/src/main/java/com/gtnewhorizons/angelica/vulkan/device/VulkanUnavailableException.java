package com.gtnewhorizons.angelica.vulkan.device;

import org.lwjgl.vulkan.VK10;

public final class VulkanUnavailableException extends RuntimeException {

    public VulkanUnavailableException(String reason) {
        super(reason, null, false, false);
    }

    static void checkDriver(int result, String call) {
        if (result < VK10.VK_SUCCESS) throw new VulkanUnavailableException(call + " failed: " + Vk.describe(result));
    }
}
