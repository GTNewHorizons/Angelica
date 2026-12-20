package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;

class PerFrameBlockReadOnlyTest {

    private static final PerFrameUniformBlock BLOCK = new PerFrameUniformBlock(List.of(
        new Member("cameraPosition", UniformType.VEC3),
        new Member("rainStrength", UniformType.FLOAT)));

    private static final PerFrameUniformBlock PER_PASS = new PerFrameUniformBlock(List.of(new Member("gbufferModelView", UniformType.MAT4)));

    private static final String DUAL_SOURCE = """
        #version 330 core
        out vec4 fragColor;
        void main() { fragColor = gbufferModelView * vec4(cameraPosition, rainStrength); }
        """;

    @Test
    void injectedBlocksAreDecoratedNonWritable() {
        final String injected = ShaderTransformChain.inject(DUAL_SOURCE, BLOCK, PER_PASS);
        final ByteBuffer spirv = compileOrFail(injected, Shaderc.shaderc_fragment_shader);
        try {
            final StageReflection refl = SpirvReflector.reflectStage(spirv, ShaderType.FRAGMENT, 0);
            for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
                final BlockReflection block = refl.blocks()[b];
                assertTrue(block.size() > 0, "block " + b + " must be present for this assertion to mean anything");
                assertTrue(block.readOnly(), "block " + b + " must carry NonWritable or Vulkan rejects every pipeline that uses it");
            }
        } finally {
            memFree(spirv);
        }
    }
}
