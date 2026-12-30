package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("stages")
    void pointSizeIsWrittenLastOnTopOfTheRemap(ShaderType stage, String source, int remaps, int wrappedEmits) {
        final String remapped = ShaderTransform.applyPrewarmTransformsFull(optionsFor(stage), source, stage.id, null, null).source();
        final String sized = LastStageRewrite.apply(remapped, stage.id, true, 0);
        assertEquals(remaps, count(sized, REMAP), sized);
        assertEquals(wrappedEmits, count(sized, "{ gl_PointSize = " + LastStageRewrite.CONSTANT + ";\nEmitVertex(); }"), sized);
        assertEquals(stage == ShaderType.GEOMETRY ? 2 : 1, count(sized, "gl_PointSize = " + LastStageRewrite.CONSTANT + ";"), sized);
        assertCompiles(sized, stage);
    }

    @Test
    void pointSizeJoinsARedeclaredOutputBlockOnly() {
        final String sized = LastStageRewrite.apply("""
            #version 460 core
            layout(points) in;
            layout(points, max_vertices = 1) out;
            in gl_PerVertex { vec4 gl_Position; } gl_in[];
            out gl_PerVertex { vec4 gl_Position; };
            void main() {
                gl_Position = gl_in[0].gl_Position;
                EmitVertex();
            }
            """, ShaderType.GEOMETRY.id, true, 0);
        assertEquals(1, count(sized, "float gl_PointSize;"), sized);
        assertCompiles(sized, ShaderType.GEOMETRY);
    }

    static Stream<Arguments> wrappedMains() {
        return Stream.of(
            Arguments.of("size written in a branch", """
                #version 460 core
                uniform float u_z;
                void main() {
                    gl_Position = vec4(0.0);
                    if (u_z > 0.0) gl_PointSize = 2.0;
                }
                """),
            Arguments.of("first declaration conditional", """
                #version 460 core
                #ifdef ABSENT
                uniform float u_z;
                #endif
                void main() { gl_Position = vec4(0.0); }
                """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wrappedMains")
    void pointSizeIsWrittenAfterTheWholeBody(String label, String source) {
        final String sized = LastStageRewrite.apply(source, ShaderType.VERTEX.id, true, 0);
        assertEquals(1, count(sized, "gl_PointSize = " + LastStageRewrite.CONSTANT + ";"), sized);
        assertTrue(sized.indexOf("angelica_last_stage_body();") < sized.indexOf("gl_PointSize = " + LastStageRewrite.CONSTANT), sized);
        assertCompiles(sized, ShaderType.VERTEX);
    }

    @Test
    void pointSizeReachesEmitsBehindAMacro() {
        final String sized = LastStageRewrite.apply("""
            #version 460 core
            #define EMIT EmitVertex()
            layout(points) in;
            layout(points, max_vertices = 2) out;
            void main() {
                EMIT;
                EMIT;
            }
            """, ShaderType.GEOMETRY.id, true, 0);
        assertEquals(2, count(sized, "gl_PointSize = " + LastStageRewrite.CONSTANT + ";"), sized);
        assertCompiles(sized, ShaderType.GEOMETRY);
    }

    static Stream<Arguments> nowhereToWrite() {
        return Stream.of(
            Arguments.of(ShaderType.VERTEX, "#version 460 core\nvoid other() {}\n"),
            Arguments.of(ShaderType.GEOMETRY, "#version 460 core\nlayout(points) in;\nlayout(points, max_vertices = 1) out;\nvoid main() {}\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nowhereToWrite")
    void pointSizeRewriteGivesNullWithNowhereToWrite(ShaderType stage, String source) {
        assertNull(LastStageRewrite.apply(source, stage.id, true, 0));
    }

    static Stream<Arguments> clipDistances() {
        return Stream.of(
            Arguments.of("early return", ShaderType.VERTEX, 2, 1, """
                #version 460 core
                uniform float u_z;
                void main() {
                    gl_Position = vec4(u_z);
                    gl_ClipDistance[1] = u_z;
                    if (u_z > 0.0) return;
                    gl_ClipDistance[0] = 1.0;
                }
                """),
            Arguments.of("whole array", ShaderType.VERTEX, 3, 1, """
                #version 460 core
                const int PLANES = 3;
                out float gl_ClipDistance[PLANES];
                void main() {
                    gl_Position = vec4(0.0);
                    gl_ClipDistance = float[PLANES](1.0, -1.0, 1.0);
                }
                """),
            Arguments.of("redeclared block", ShaderType.VERTEX, 2, 1, """
                #version 460 core
                out gl_PerVertex { vec4 gl_Position; float gl_ClipDistance[2]; };
                void main() {
                    gl_Position = vec4(0.0);
                    gl_ClipDistance[1] = 1.0;
                }
                """),
            Arguments.of("emit in a function", ShaderType.GEOMETRY, 2, 1, """
                #version 460 core
                layout(points) in;
                layout(points, max_vertices = 2) out;
                void emit(float d) {
                    gl_ClipDistance[0] = d;
                    gl_ClipDistance[1] = -1.0;
                    EmitVertex();
                }
                void main() {
                    emit(1.0);
                    emit(2.0);
                }
                """),
            Arguments.of("evaluation", ShaderType.TESSELATION_EVAL, 1, 1, """
                #version 460 core
                layout(triangles) in;
                void main() {
                    gl_Position = gl_in[0].gl_Position;
                    gl_ClipDistance[0] = gl_in[0].gl_ClipDistance[0];
                }
                """),
            Arguments.of("geometry", ShaderType.GEOMETRY, 2, 2, """
                #version 460 core
                layout(points) in;
                layout(points, max_vertices = 2) out;
                void main() {
                    gl_ClipDistance[0] = 1.0;
                    gl_ClipDistance[1] = -1.0;
                    EmitVertex();
                    if (gl_in[0].gl_Position.x > 0.0) EmitVertex();
                }
                """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clipDistances")
    void disabledClipPlanesAreZeroedLast(String name, ShaderType stage, int distances, int places, String source) {
        final String both = LastStageRewrite.apply(source, stage.id, true, distances);
        for (int i = 0; i < distances; i++) {
            final String zero = "if ((ANGELICA_DISABLED_CLIP_PLANES & " + (1 << i) + "u) != 0u) gl_ClipDistance[" + i + "] = 0.0;";
            assertEquals(places, count(both, zero), both);
            if (stage == ShaderType.GEOMETRY) assertTrue(both.indexOf(zero) > both.indexOf("gl_ClipDistance[1] = - 1.0;"), both);
            else assertTrue(both.contains("angelica_last_stage_body();") && both.indexOf(zero) > both.indexOf("angelica_last_stage_body();"), both);
        }
        assertCompiles(both, stage);
        final String clipOnly = LastStageRewrite.apply(source, stage.id, false, distances);
        assertEquals(0, count(clipOnly, "gl_PointSize"), clipOnly);
        assertCompiles(clipOnly, stage);
    }

    private static void assertCompiles(String source, ShaderType stage) {
        final SpirvCompiler.Result r = SpirvCompiler.compile(source, ShaderTransform.shaderKindFor(stage.id), "clipz", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), r.error());
        memFree(r.spirv());
    }

    private static TransformOptions optionsFor(ShaderType clipZStage) {
        final TransformOptions o = ShaderTransformChain.SDL_OPTIONS;
        return new TransformOptions(o.samplerlessReadonlyImages(), o.clipZRemap(), o.clipDistanceBlock(), o.stripUnusedSamplers(), o.samplerSlots(),
            o.textureSlots(), o.hoistDerivatives(), o.compileOptions(), clipZStage, o.injectedStages(), o.reflectedStages(), o.prewarmedStages(), true, false);
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) n++;
        return n;
    }
}
