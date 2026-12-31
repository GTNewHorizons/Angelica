package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLStdinc;
import org.lwjgl.system.Configuration;

final class MacVulkanLoader {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private MacVulkanLoader() {}

    static void apply(VulkanInstance.Loader loader) {
        final MacVulkanDriver.Located vk = MacVulkanDriver.locate();
        if (vk.source() == MacVulkanDriver.Source.NONE) return;
        final String icd = MacVulkanDriver.icdToExport(vk);
        if (icd != null) SDLStdinc.SDL_setenv_unsafe("VK_DRIVER_FILES", icd, 1);
        if (loader == VulkanInstance.Loader.SYSTEM) {
            Configuration.VULKAN_LIBRARY_NAME.set(vk.library());
        } else if (vk.source() != MacVulkanDriver.Source.ENV && !SDLHints.SDL_SetHint(SDLHints.SDL_HINT_VULKAN_LIBRARY, vk.library())) {
            LOG.warn("Could not point SDL at {} {}: {}", vk.driver(), vk.library(), SDLError.SDL_GetError());
        }
        LOG.info("Vulkan library ({}, {}): {}", vk.source(), vk.driver(), vk.library());
    }
}
