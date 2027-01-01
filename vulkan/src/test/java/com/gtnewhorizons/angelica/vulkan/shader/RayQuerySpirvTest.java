package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RayQuerySpirvTest {

    @Test
    void anAccelerationStructureTheCompilerDropsIsAnError() {
        final String error = SpirvCompiler.compile("""
            #version 460
            #extension GL_EXT_ray_query : require
            uniform uvec2 address;
            void main() {
                rayQueryEXT rq;
                rayQueryInitializeEXT(rq, accelerationStructureEXT(address), 0u, 0xFFu, vec3(0.0), 0.0, vec3(0.0, 0.0, 1.0), 1.0);
            }
            """, Shaderc.shaderc_fragment_shader, "tlas", SpirvCompiler.Options.vulkanForced460Core(), false).error();
        assertTrue(error != null && error.contains("a ray query has no acceleration structure"), error);
    }
}
