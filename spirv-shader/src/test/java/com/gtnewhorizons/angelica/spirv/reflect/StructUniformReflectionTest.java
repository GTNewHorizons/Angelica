package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;

class StructUniformReflectionTest {

    private static final String FRAGMENT = """
        #version 430 core
        struct Inner { vec2 a; float w[2]; };
        struct Light { vec4 color; Inner inner; };
        uniform Light light;
        uniform Light lights[2];
        uniform Inner grid[2][3];
        uniform float steps[2][3];
        uniform vec4 last;
        out vec4 fragColor;
        void main() {
            fragColor = light.color + lights[1].color * lights[1].inner.w[1] + grid[1][2].a.x + steps[1][2] + last;
        }
        """;

    @Test
    void everyStructMemberAndInnerArrayIsItsOwnUniform() {
        final ByteBuffer spirv = compileOrFail(FRAGMENT, Shaderc.shaderc_fragment_shader, SpirvCompiler.Options.vulkanRelaxed());
        final StageReflection refl;
        try {
            refl = SpirvReflector.reflectStage(spirv, ShaderType.FRAGMENT, 0);
        } finally {
            MemoryUtil.memFree(spirv);
        }
        final List<String> layout = refl.uboMembers().stream()
            .map(m -> m.name() + " @" + m.offset() + " x" + m.arrayLen() + " stride " + m.arrayStride() + " vec" + m.vectorSize()).toList();
        assertEquals(List.of(
            "light.color @0 x1 stride 0 vec4", "light.inner.a @16 x1 stride 0 vec2", "light.inner.w @32 x2 stride 16 vec1",
            "lights[0].color @64 x1 stride 0 vec4", "lights[0].inner.a @80 x1 stride 0 vec2", "lights[0].inner.w @96 x2 stride 16 vec1",
            "lights[1].color @128 x1 stride 0 vec4", "lights[1].inner.a @144 x1 stride 0 vec2", "lights[1].inner.w @160 x2 stride 16 vec1",
            "grid[0][0].a @192 x1 stride 0 vec2", "grid[0][0].w @208 x2 stride 16 vec1",
            "grid[0][1].a @240 x1 stride 0 vec2", "grid[0][1].w @256 x2 stride 16 vec1",
            "grid[0][2].a @288 x1 stride 0 vec2", "grid[0][2].w @304 x2 stride 16 vec1",
            "grid[1][0].a @336 x1 stride 0 vec2", "grid[1][0].w @352 x2 stride 16 vec1",
            "grid[1][1].a @384 x1 stride 0 vec2", "grid[1][1].w @400 x2 stride 16 vec1",
            "grid[1][2].a @432 x1 stride 0 vec2", "grid[1][2].w @448 x2 stride 16 vec1",
            "steps[0] @480 x3 stride 16 vec1", "steps[1] @528 x3 stride 16 vec1",
            "last @576 x1 stride 0 vec4"), layout);
    }
}
