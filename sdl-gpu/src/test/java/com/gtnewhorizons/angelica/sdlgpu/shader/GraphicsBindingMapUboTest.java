package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GraphicsBindingMapUboTest {

    private static final String LOOSE = "layout(std140, binding = %d) uniform DefaultUniformBlock { int flag; vec4 tint; };\n";
    private static final String NAMED = "layout(std140, binding = %d) uniform Named { mat4 mvp; vec4 scale; };\n";

    @ParameterizedTest(name = "{0}")
    @CsvSource({"loose, 1, -1, 0, 32", "named, 1, 0, 80, 80", "loose then named, 2, 1, 80, 32", "named then loose, 2, 1, 80, 32"})
    void looseUniformsComeBeforeTheNamedBlock(String blocks, int count, int namedSlot, int namedSize, int reflectedSize) {
        final boolean loose = blocks.contains("loose");
        final boolean named = blocks.contains("named");
        final boolean namedFirst = blocks.startsWith("named");
        final String source = "#version 460 core\n"
            + (loose ? LOOSE.formatted(namedFirst ? 1 : 0) : "")
            + (named ? NAMED.formatted(namedFirst ? 0 : 1) : "")
            + "void main() { gl_Position = vec4(1.0)" + (loose ? " + tint * float(flag)" : "") + (named ? " + mvp * scale" : "") + "; }\n";
        final ByteBuffer spirv = compileOrFail(source, Shaderc.shaderc_vertex_shader);
        try {
            final ShaderManager.GraphicsBindingMap map = ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_VERTEX_SHADER);
            final StageReflection reflection = ShaderManager.reflectStage(spirv, ShaderType.VERTEX);
            assertEquals(count, reflection.counts().numUBOs());
            assertEquals(namedSlot, map.externalUboSlot());
            assertEquals(namedSize, map.externalUboSize());
            assertEquals(reflectedSize, reflection.uboSize());
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }
}
