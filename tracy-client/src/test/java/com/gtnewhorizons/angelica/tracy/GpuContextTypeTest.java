package com.gtnewhorizons.angelica.tracy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GpuContextTypeTest {

    @Test
    void vulkanIsTwoAndEverythingElseIsOpenGl() {
        assertEquals(2, TracyClientBackend.gpuContextType("Vulkan"));
        assertEquals(2, TracyClientBackend.gpuContextType("Vulkan (one time per render pass)"));
        assertEquals(1, TracyClientBackend.gpuContextType("OpenGL"));
    }
}
