package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

public final class ShaderModules {

    private final VkDevice device;

    public ShaderModules(VkDevice device) {
        this.device = device;
    }

    public long create(ByteBuffer spirv, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkShaderModuleCreateInfo info = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spirv);
            final LongBuffer handle = stack.mallocLong(1);
            Vk.check(VK10.vkCreateShaderModule(device, info, null, handle), "vkCreateShaderModule");
            final long module = handle.get(0);
            DebugNames.name(VK10.VK_OBJECT_TYPE_SHADER_MODULE, module, name);
            return module;
        }
    }

    public void destroy(long module) {
        if (module == VK10.VK_NULL_HANDLE) return;
        VK10.vkDestroyShaderModule(device, module, null);
    }
}
