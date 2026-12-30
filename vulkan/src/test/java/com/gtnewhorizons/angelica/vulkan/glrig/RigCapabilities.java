package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.vulkan.gl.VulkanCapabilityNames;
import org.lwjgl.opengl.GLContext;

import java.lang.reflect.Field;

final class RigCapabilities {

    private RigCapabilities() {}

    static void advertise() {
        final Object capabilities = GLContext.getCapabilities();
        for (Field flag : capabilities.getClass().getFields()) {
            try {
                flag.setBoolean(capabilities, VulkanCapabilityNames.ALL.contains(flag.getName()));
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
    }
}
