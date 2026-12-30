package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.util.concurrent.atomic.AtomicBoolean;

final class GlErrors {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final AtomicBoolean OUT_OF_MEMORY_REPORTED = new AtomicBoolean();

    private GlErrors() {}

    static boolean record(int error) {
        if (error == GL11.GL_NO_ERROR) return false;
        GLStateManager.recordError(error);
        return true;
    }

    static boolean reject(int error) {
        GLStateManager.recordError(error);
        return false;
    }

    static void reportOutOfMemory(VulkanException e) {
        if (!Vk.isOutOfMemory(e.result())) throw e;
        GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
        if (OUT_OF_MEMORY_REPORTED.compareAndSet(false, true)) LOG.warn("A GL call was left out for lack of memory; this is logged only once", e);
    }
}
