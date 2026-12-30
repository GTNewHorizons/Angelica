package com.gtnewhorizons.angelica.vulkan.device;

import org.lwjgl.vulkan.VK10;

public final class ApiVersion {

    private ApiVersion() {}

    public static boolean atLeast(int version, int required) {
        return Integer.compareUnsigned(version, required) >= 0;
    }

    public static String format(int version) {
        return VK10.VK_API_VERSION_MAJOR(version) + "." + VK10.VK_API_VERSION_MINOR(version) + "." + VK10.VK_API_VERSION_PATCH(version);
    }
}
