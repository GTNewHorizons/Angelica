package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;
class PerFrameBlockReflectionTest {

    private static final String BLOCK_GLSL = """
        layout(std140) buffer AngelicaPerFrame {
            vec3 cameraPosition;
            float frameTimeCounter;
            mat4 gbufferModelView;
            vec4 fogColor;
            float rainStrength;
        };
        """;

    private static String shaderUsing(String expr) {
        return "#version 330 core\n" + BLOCK_GLSL + "out vec4 fragColor;\nvoid main() { fragColor = " + expr + "; }\n";
    }

    @Test
    void reflectsStorageBlockMembersAtStd140Offsets() {
        final Map<String, Integer> offsets = perFrameOffsetsOf(shaderUsing("vec4(cameraPosition, 1.0)"));

        assertEquals(0, offsets.get("cameraPosition"));
        assertEquals(12, offsets.get("frameTimeCounter"));
        assertEquals(16, offsets.get("gbufferModelView"));
        assertEquals(80, offsets.get("fogColor"));
        assertEquals(96, offsets.get("rainStrength"));
    }

    @Test
    void offsetsAreIdenticalAcrossProgramsReferencingDifferentMembers() {
        assertEquals(perFrameOffsetsOf(shaderUsing("vec4(cameraPosition, 1.0)")), perFrameOffsetsOf(shaderUsing("vec4(rainStrength)")), "a shader touching only the last member must still see every member at the same offset");
    }

    @Test
    void ignoresUnrelatedStorageBlocks() {
        final String src = """
            #version 430 core
            layout(std430) buffer PackOwnedBuffer { vec4 packData[4]; };
            out vec4 fragColor;
            void main() { fragColor = packData[0]; }
            """;
        final StageReflection refl = reflect(src);
        for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
            assertTrue(refl.blocks()[b].members().isEmpty());
            assertEquals(-1, refl.blocks()[b].binding());
            assertEquals(0, refl.blocks()[b].size());
        }
    }

    @Test
    void reportsBlockSizeAndBinding() {
        final BlockReflection block = reflect(shaderUsing("vec4(rainStrength)")).blocks()[PerFrameBlockInjector.BLOCK_PER_FRAME];
        assertEquals(100, block.size());
        assertTrue(block.binding() >= 0);
    }

    @Test
    void reflectsThePerPassBlockIndependently() {
        final String src = """
            #version 330 core
            layout(std140) buffer AngelicaPerPass {
                mat4 gbufferModelView;
                vec3 fogColor;
            };
            out vec4 fragColor;
            void main() { fragColor = gbufferModelView * vec4(fogColor, 1.0); }
            """;
        final StageReflection refl = reflect(src);
        final BlockReflection perPass = refl.blocks()[PerFrameBlockInjector.BLOCK_PER_PASS];
        assertEquals(0, refl.blocks()[PerFrameBlockInjector.BLOCK_PER_FRAME].size(), "per-frame block absent");
        assertEquals(2, perPass.members().size());
        assertEquals(0, perPass.members().get(0).offset());
        assertEquals(64, perPass.members().get(1).offset());
    }

    private static Map<String, Integer> perFrameOffsetsOf(String source) {
        final Map<String, Integer> out = new LinkedHashMap<>();
        for (UboMember m : reflect(source).blocks()[PerFrameBlockInjector.BLOCK_PER_FRAME].members()) out.put(m.name(), m.offset());
        return out;
    }

    private static StageReflection reflect(String source) {
        final ByteBuffer spirv = compileOrFail(source, Shaderc.shaderc_fragment_shader);
        try {
            return SpirvReflector.reflectStage(spirv, ShaderType.FRAGMENT, 0);
        } finally {
            memFree(spirv);
        }
    }
}
