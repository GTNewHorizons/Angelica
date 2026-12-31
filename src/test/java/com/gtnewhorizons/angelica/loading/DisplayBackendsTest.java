package com.gtnewhorizons.angelica.loading;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.vulkan.VulkanGate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class DisplayBackendsTest {

    @BeforeEach
    void configuresVulkan() {
        assertNull(getClass().getResource("/org/lwjglx/opengl/Display.class"), "LWJGL3 is on the class path, this test proves nothing");
        BackendOptions.latch(BackendOptions.Choice.VULKAN, "", null, 0, 0, true, false);
    }

    @AfterEach
    void restore() {
        BackendOptions.latch(BackendOptions.Choice.OPENGL, "", null, 0, 0, true, false);
    }

    @Test
    void withoutLwjgl3NoBackendTakesTheWindow() {
        assertTrue(BackendOptions.vulkanRequested() && BackendOptions.sdlGpuRequested());
        assertFalse(DisplayBackends.vulkan());
        assertFalse(DisplayBackends.sdlGpu());
        assertFalse(DisplayBackends.takeWindow(() -> fail("no window to make")));
    }

    @Test
    void withoutLwjgl3TheGatesAnswer() {
        assertNotNull(VulkanGate.missingRequirement());
        assertFalse(VulkanGate.isActive());
        assertTrue(VulkanGate.class.getDeclaredMethods().length > 0, "VulkanGate does not load without LWJGL 3");
        assertNotNull(SDLGPUGate.missingRequirement());
        VulkanGate.ensureDrawableInstalled();
        SDLGPUGate.ensureDrawableInstalled();
    }
}
