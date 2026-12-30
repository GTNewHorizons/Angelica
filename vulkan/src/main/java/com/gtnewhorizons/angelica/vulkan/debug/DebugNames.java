package com.gtnewhorizons.angelica.vulkan.debug;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDebugUtilsObjectNameInfoEXT;
import org.lwjgl.vulkan.VkDevice;

public final class DebugNames {

    private static volatile VkDevice device;

    private DebugNames() {}

    public static void enable(@Nullable VkDevice named) {
        device = named;
    }

    public static boolean enabled() {
        return device != null;
    }

    public static void name(int objectType, long handle, @Nullable String name) {
        final VkDevice d = device;
        if (d == null || handle == VK10.VK_NULL_HANDLE || name == null || name.isEmpty()) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDebugUtilsObjectNameInfoEXT info = VkDebugUtilsObjectNameInfoEXT.calloc(stack)
                .sType$Default()
                .objectType(objectType)
                .objectHandle(handle)
                .pObjectName(stack.UTF8(name));
            Vk.check(EXTDebugUtils.vkSetDebugUtilsObjectNameEXT(d, info), "vkSetDebugUtilsObjectNameEXT");
        }
    }
}
