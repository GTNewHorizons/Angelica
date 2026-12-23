package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.lwjgl.system.MemoryUtil.memFree;

class ClipZRemapTest {

    private static final String REMAP = "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n";

    private static final String VERTEX = """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
        }
        """;

    private static final String GEOMETRY = """
        #version 460 core
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 4) out;
        layout(location = 0) in vec4 v_Color[];
        layout(location = 0) out vec4 g_Color;
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                g_Color = v_Color[i];
                EmitVertex();
            }
            gl_Position = gl_in[0].gl_Position;
            if (v_Color[0].a > 0.5) EmitVertex();
            EndPrimitive();
        }
        """;

    static Stream<Arguments> stages() {
        return Stream.of(
            Arguments.of(ShaderType.VERTEX, VERTEX, 1, 0),
            Arguments.of(ShaderType.GEOMETRY, GEOMETRY, 2, 2));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stages")
    void remapRunsBeforeEveryEmittedPosition(ShaderType stage, String source, int remaps, int wrappedEmits) {
        final String transformed = ShaderTransform.applyPrewarmTransformsFull(optionsFor(stage), source, stage.id, null, null).source();
        assertEquals(remaps, count(transformed, REMAP), transformed);
        assertEquals(wrappedEmits, count(transformed, "{ " + REMAP + "EmitVertex(); }"), transformed);
        assertCompiles(transformed, stage);
    }

    static Stream<Arguments> mains() {
        return Stream.of(
            Arguments.of("early return", "void main() { gl_Position = vec4(u_z); if (u_z > 0.0) return; gl_Position.x = 1.0; }", true),
            Arguments.of("early return behind a prototype", "void main();\nvoid main() { gl_Position = vec4(u_z); if (u_z > 0.0) return; gl_Position.x = 1.0; }", true),
            Arguments.of("return in another function", "float twice(float v) { return v * 2.0; }\nvoid main() { gl_Position = vec4(twice(u_z)); }", false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mains")
    void onlyAMainThatMayReturnEarlyIsWrapped(String name, String main, boolean wrapped) {
        final String source = "#version 460 core\nuniform float u_z;\n" + main + "\n";
        final String remapped = ShaderTransform.applyPrewarmTransformsFull(ShaderTransformChain.SDL_OPTIONS, source, ShaderType.VERTEX.id, null, null).source();
        assertEquals(1, count(remapped, REMAP), remapped);
        assertEquals(wrapped, remapped.contains("angelica_clip_z_body();\n" + REMAP), remapped);
        assertCompiles(remapped, ShaderType.VERTEX);
    }

    private static void assertCompiles(String source, ShaderType stage) {
        final SpirvCompiler.Result r = SpirvCompiler.compile(source, ShaderTransform.shaderKindFor(stage.id), "clipz", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), r.error());
        memFree(r.spirv());
    }

    private static TransformOptions optionsFor(ShaderType clipZStage) {
        final TransformOptions o = ShaderTransformChain.SDL_OPTIONS;
        return new TransformOptions(o.samplerlessReadonlyImages(), o.clipZRemap(), o.clipDistanceBlock(), o.stripUnusedSamplers(), o.samplerSlots(),
            o.textureSlots(), o.hoistDerivatives(), o.compileOptions(), clipZStage, o.injectedStages(), o.reflectedStages(), o.prewarmedStages());
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) n++;
        return n;
    }
}
