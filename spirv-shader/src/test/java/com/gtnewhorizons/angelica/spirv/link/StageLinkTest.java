package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.SpirvTestShaders;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lwjgl.system.MemoryUtil.memFree;

class StageLinkTest {

    record Stage(ShaderType type, String source) {}

    private static final Stage VS_TO_TESS = new Stage(ShaderType.VERTEX, """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        layout(location = 2) out vec4 v_Color;
        layout(location = 0) out vec2 v_TexCoord;
        layout(location = 1) out float v_Fog;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
            v_Color = vec4(a_Position, 1.0);
            v_TexCoord = a_Position.xy;
            v_Fog = a_Position.z;
        }
        """);

    private static final Stage TCS = new Stage(ShaderType.TESSELATION_CONTROL, """
        #version 460 core
        layout(vertices = 3) out;
        layout(location = 5) in vec4 v_Color[];
        layout(location = 3) in vec2 v_TexCoord[];
        layout(location = 4) in float v_Fog[];
        layout(location = 1) out vec4 tc_Color[];
        layout(location = 0) out vec2 tc_TexCoord[];
        layout(location = 3) patch out vec4 p_Edge;
        layout(location = 2) patch out float p_Scale;
        void main() {
            gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
            tc_Color[gl_InvocationID] = v_Color[gl_InvocationID];
            tc_TexCoord[gl_InvocationID] = v_TexCoord[gl_InvocationID] * v_Fog[gl_InvocationID];
            p_Edge = vec4(1.0);
            p_Scale = 2.0;
            gl_TessLevelOuter[0] = 1.0;
            gl_TessLevelOuter[1] = 1.0;
            gl_TessLevelOuter[2] = 1.0;
            gl_TessLevelInner[0] = 1.0;
        }
        """);

    private static final Stage TES = new Stage(ShaderType.TESSELATION_EVAL, """
        #version 460 core
        layout(triangles, equal_spacing, ccw) in;
        layout(location = 6) in vec4 tc_Color[];
        layout(location = 7) in vec2 tc_TexCoord[];
        layout(location = 4) patch in vec4 p_Edge;
        layout(location = 5) patch in float p_Scale;
        layout(location = 3) out vec4 te_Color;
        layout(location = 1) out vec2 te_TexCoord;
        void main() {
            gl_Position = gl_in[0].gl_Position * gl_TessCoord.x + gl_in[1].gl_Position * gl_TessCoord.y + gl_in[2].gl_Position * gl_TessCoord.z;
            te_Color = tc_Color[0] * p_Edge;
            te_TexCoord = tc_TexCoord[0] * p_Scale;
        }
        """);

    private static final Stage FS_AFTER_TESS = new Stage(ShaderType.FRAGMENT, """
        #version 460 core
        layout(location = 0) in vec4 te_Color;
        layout(location = 2) in vec2 te_TexCoord;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = te_Color + vec4(te_TexCoord, 0.0, 0.0);
        }
        """);

    private static final Stage VS_TO_GEOM = new Stage(ShaderType.VERTEX, """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        layout(location = 1) out vec4 v_Color;
        layout(location = 0) out vec3 v_Normal;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
            v_Color = vec4(a_Position, 1.0);
            v_Normal = a_Position;
        }
        """);

    private static final Stage GS = new Stage(ShaderType.GEOMETRY, """
        #version 460 core
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        layout(location = 4) in vec4 v_Color[];
        layout(location = 5) in vec3 v_Normal[];
        layout(location = 2) out vec4 g_Color;
        layout(location = 0) out vec3 g_Normal;
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                g_Color = v_Color[i];
                g_Normal = v_Normal[i];
                EmitVertex();
            }
            EndPrimitive();
        }
        """);

    private static final Stage FS_AFTER_GEOM = new Stage(ShaderType.FRAGMENT, """
        #version 460 core
        layout(location = 1) in vec4 g_Color;
        layout(location = 3) in vec3 g_Normal;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = g_Color + vec4(g_Normal, 0.0);
        }
        """);

    private static final Stage FS_AFTER_VS = new Stage(ShaderType.FRAGMENT, """
        #version 460 core
        layout(location = 4) in vec4 v_Color;
        layout(location = 2) in vec3 v_Normal;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = v_Color + vec4(v_Normal, 0.0);
        }
        """);

    private static final Stage VS_BLOCK = new Stage(ShaderType.VERTEX, """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        layout(location = 3) out VertexData { vec4 color; vec3 normal; } vOut;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
            vOut.color = vec4(a_Position, 1.0);
            vOut.normal = a_Position;
        }
        """);

    private static final Stage GS_BLOCK = new Stage(ShaderType.GEOMETRY, """
        #version 460 core
        layout(points) in;
        layout(points, max_vertices = 1) out;
        layout(location = 0) in VertexData { vec4 color; vec3 normal; } vIn[];
        layout(location = 0) out vec4 g_Color;
        void main() {
            gl_Position = gl_in[0].gl_Position;
            g_Color = vIn[0].color + vec4(vIn[0].normal, 0.0);
            EmitVertex();
            EndPrimitive();
        }
        """);

    static Stream<Arguments> programs() {
        return Stream.of(
            Arguments.of("vertexFragment", List.of(VS_TO_GEOM, FS_AFTER_VS)),
            Arguments.of("vertexGeometryFragment", List.of(VS_TO_GEOM, GS, FS_AFTER_GEOM)),
            Arguments.of("vertexGeometryInterfaceBlock", List.of(VS_BLOCK, GS_BLOCK)),
            Arguments.of("vertexTessellationFragment", List.of(VS_TO_TESS, TCS, TES, FS_AFTER_TESS)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("programs")
    void consumerInputsTakeProducerOutputLocations(String name, List<Stage> pipeline) {
        final LinkedProgram prog = compile(pipeline);
        try {
            ProgramLinker.linkVaryings(prog);
            for (int i = 1; i < pipeline.size(); i++) {
                final StageReflection producer = prog.stages[pipeline.get(i - 1).type().ordinal()].reflection;
                final StageProgram consumer = prog.stages[pipeline.get(i).type().ordinal()];
                final StageReflection linked = SpirvReflector.reflectStage(consumer.spirv, consumer.type, 0);
                assertNotEquals(locations(producer.outputs()), locations(consumer.reflection.inputs()), consumer.type + " declared locations must differ from its producer's");
                assertEquals(locations(producer.outputs()), locations(linked.inputs()), consumer.type + " inputs");
            }
        } finally {
            free(prog);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("programs")
    void builtinBlocksAreNotReflected(String name, List<Stage> pipeline) {
        final LinkedProgram prog = compile(pipeline);
        try {
            for (Stage stage : pipeline) {
                final StageReflection refl = prog.stages[stage.type().ordinal()].reflection;
                assertFalse(Stream.concat(refl.inputs().stream(), refl.outputs().stream()).anyMatch(v -> v.name().startsWith("gl_")), stage.type() + " reflected a builtin");
            }
        } finally {
            free(prog);
        }
    }

    @Test
    void tessellationPatchVariablesAreFlagged() {
        final LinkedProgram prog = compile(List.of(VS_TO_TESS, TCS, TES, FS_AFTER_TESS));
        try {
            assertEquals(Set.of("p_Edge", "p_Scale"), patchNames(prog.tessControl.reflection.outputs()));
            assertEquals(Set.of("p_Edge", "p_Scale"), patchNames(prog.tessEval.reflection.inputs()));
        } finally {
            free(prog);
        }
    }

    @Test
    void computeLinkFillsTheComputeStage() {
        final ByteBuffer spirv = compileOrFail(SpirvTestShaders.HIZ_INIT_GLSL, Shaderc.shaderc_compute_shader);
        try {
            final LinkedProgram prog = new LinkedProgram(16);
            ProgramLinker.linkCompute(prog, SpirvReflector.reflectStage(spirv, ShaderType.COMPUTE, 0), Set.of(), Map.of());
            final int loc = prog.nameToLocation.getInt("dstSize");
            assertEquals(List.of("u_DepthSrc"), prog.compute.samplerNames);
            assertEquals(List.of("u_HizMip0"), prog.compute.imageNames);
            assertNotEquals(0, prog.compute.uboSize);
            assertEquals(0, prog.fragment.uboSize);
            assertSame(prog.compute.memberInfo.get(loc), prog.memberInfo(loc));
        } finally {
            memFree(spirv);
        }
    }

    @Test
    void locationCountsCoverArraysMatricesAndDoubles() {
        final ByteBuffer spirv = compileOrFail("""
            #version 460 core
            layout(location = 0) out float f[3];
            layout(location = 3) out mat4 m;
            layout(location = 7) out dvec4 d;
            layout(location = 9) out vec2 v;
            void main() {
                f[0] = 0.0; f[1] = 1.0; f[2] = 2.0;
                m = mat4(1.0);
                d = dvec4(1.0);
                v = vec2(1.0);
                gl_Position = vec4(0.0);
            }
            """, Shaderc.shaderc_vertex_shader);
        try {
            final StageReflection refl = SpirvReflector.reflectStage(spirv, ShaderType.VERTEX, 0);
            assertEquals(Map.of("f", 3, "m", 4, "d", 2, "v", 1), refl.outputs().stream().collect(Collectors.toMap(StageVariable::name, StageVariable::locationCount)));
        } finally {
            memFree(spirv);
        }
    }

    @Test
    void perVertexArraysTakeOneLocationPerElementType() {
        final LinkedProgram prog = compile(List.of(VS_TO_TESS, TCS, TES, FS_AFTER_TESS));
        try {
            final Stream<StageVariable> arrayed = Stream.of(prog.tessControl.reflection.inputs(), prog.tessControl.reflection.outputs(), prog.tessEval.reflection.inputs()).flatMap(List::stream);
            assertEquals(Set.of(1), arrayed.map(StageVariable::locationCount).collect(Collectors.toSet()));
        } finally {
            free(prog);
        }
    }

    static Stream<Arguments> preRasterPrograms() {
        return Stream.of(
            Arguments.of(List.of(ShaderType.VERTEX, ShaderType.FRAGMENT), ShaderType.VERTEX),
            Arguments.of(List.of(ShaderType.VERTEX, ShaderType.GEOMETRY, ShaderType.FRAGMENT), ShaderType.GEOMETRY),
            Arguments.of(List.of(ShaderType.VERTEX, ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL, ShaderType.FRAGMENT), ShaderType.TESSELATION_EVAL),
            Arguments.of(List.of(ShaderType.VERTEX, ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL, ShaderType.GEOMETRY, ShaderType.FRAGMENT), ShaderType.GEOMETRY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("preRasterPrograms")
    void lastPreRasterStage(List<ShaderType> present, ShaderType expected) {
        final LinkedProgram prog = new LinkedProgram(16);
        for (ShaderType type : present) prog.stages[type.ordinal()].spirv = ByteBuffer.allocate(Integer.BYTES);
        assertEquals(expected, ProgramLinker.lastPreRasterStage(prog).type);
    }

    @Test
    void lastPreRasterStageRequiresAVertexProcessingStage() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.fragment.spirv = ByteBuffer.allocate(Integer.BYTES);
        assertThrows(IllegalStateException.class, () -> ProgramLinker.lastPreRasterStage(prog));
    }

    @Test
    void unknownGlShaderTypeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ShaderTransform.shaderTypeFor(GL11.GL_TEXTURE_2D));
    }

    static Stream<Arguments> varyingCollisions() {
        return Stream.of(
            Arguments.of("unmatchedInputKeepsFreeLocation", List.of(out("a", 0, 1)), List.of(in("a", 3, 1, 0), in("x", 1, 1, 1)), new int[] { 0, 1 }),
            Arguments.of("unmatchedInputMovesOffMatchedLocation", List.of(out("a", 2, 1)), List.of(in("a", 0, 1, 0), in("x", 2, 1, 1)), new int[] { 2, 3 }),
            Arguments.of("movedInputClearsProducerHighestOutput", List.of(out("a", 0, 1), out("extra", 7, 1)), List.of(in("a", 1, 1, 0), in("x", 0, 1, 1)), new int[] { 0, 8 }),
            Arguments.of("unmatchedArrayOverlapsMovedInput", List.of(out("a", 4, 1)), List.of(in("a", 0, 1, 0), in("arr", 3, 3, 1)), new int[] { 4, 6 }),
            Arguments.of("matrixOutputClaimsFourLocations", List.of(out("m", 0, 4)), List.of(in("m", 5, 4, 0), in("x", 3, 1, 1)), new int[] { 0, 9 }),
            Arguments.of("extraProducerOutputsLeaveMatchesAlone", List.of(out("a", 0, 1), out("b", 5, 1), out("c", 1, 1)), List.of(in("c", 4, 1, 0)), new int[] { 1 }),
            Arguments.of("patchAndPerVertexOutputsOfOneNameKeepOwnLocations", List.of(out("v", 0, 1), outPatch("v", 5, 1)), List.of(inPatch("v", 1, 1, 0), in("v", 2, 1, 1)), new int[] { 5, 0 }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("varyingCollisions")
    void unmatchedInputsAvoidMatchedLocations(String name, List<StageVariable> producerOutputs, List<StageVariable> consumerInputs, int[] expected) {
        final ByteBuffer consumer = ByteBuffer.allocateDirect(consumerInputs.size() * Integer.BYTES).order(ByteOrder.nativeOrder());
        for (int i = 0; i < consumerInputs.size(); i++) consumer.asIntBuffer().put(i, consumerInputs.get(i).location());
        SpirvPatcher.applyVaryingMatch(consumer, reflection(List.of(), producerOutputs), reflection(consumerInputs, List.of()));
        final int[] actual = new int[consumerInputs.size()];
        consumer.asIntBuffer().get(0, actual);
        assertArrayEquals(expected, actual);
    }

    private static StageVariable out(String name, int location, int locationCount) {
        return new StageVariable(name, location, locationCount, StageVariable.NO_BINARY_OFFSET, false, 4, Spvc.SPVC_BASETYPE_FP32);
    }

    private static StageVariable in(String name, int location, int locationCount, int binaryOffset) {
        return new StageVariable(name, location, locationCount, binaryOffset, false, 4, Spvc.SPVC_BASETYPE_FP32);
    }

    private static StageVariable outPatch(String name, int location, int locationCount) {
        return new StageVariable(name, location, locationCount, StageVariable.NO_BINARY_OFFSET, true, 4, Spvc.SPVC_BASETYPE_FP32);
    }

    private static StageVariable inPatch(String name, int location, int locationCount, int binaryOffset) {
        return new StageVariable(name, location, locationCount, binaryOffset, true, 4, Spvc.SPVC_BASETYPE_FP32);
    }

    private static StageReflection reflection(List<StageVariable> inputs, List<StageVariable> outputs) {
        final StageReflection e = StageReflection.EMPTY;
        return new StageReflection(e.counts(), e.samplerNames(), e.unusedSamplerNames(), e.extraUniformNames(), e.storageImageNames(), e.uboSize(), e.uboMembers(),
            inputs, outputs, e.maxOutputLocation(), e.numReadonlyStorageBuffers(), e.numReadwriteStorageBuffers(),
            e.numReadonlyStorageTextures(), e.numReadwriteStorageTextures(), e.blocks(), e.bufferTextureNames(), e.hasFlatInputs());
    }

    static Stream<Arguments> tessellationKinds() {
        return Stream.of(
            Arguments.of(ShaderType.TESSELATION_CONTROL, Shaderc.shaderc_tess_control_shader),
            Arguments.of(ShaderType.TESSELATION_EVAL, Shaderc.shaderc_tess_evaluation_shader));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tessellationKinds")
    void tessellationStagesCompileAsTessellationKinds(ShaderType type, int expectedKind) {
        assertEquals(expectedKind, ShaderTransform.shaderKindFor(type.id));
    }

    private static LinkedProgram compile(List<Stage> pipeline) {
        final LinkedProgram prog = new LinkedProgram(16);
        for (Stage stage : pipeline) {
            final StageProgram target = prog.stages[stage.type().ordinal()];
            target.spirv = compileOrFail(stage.source(), ShaderTransform.shaderKindFor(stage.type().id));
            target.reflection = SpirvReflector.reflectStage(target.spirv, stage.type(), 0);
        }
        return prog;
    }

    private static void free(LinkedProgram prog) {
        for (StageProgram stage : prog.stages) {
            if (stage.spirv != null) memFree(stage.spirv);
        }
    }

    private static Map<String, Integer> locations(List<StageVariable> vars) {
        final Map<String, Integer> out = new HashMap<>();
        for (StageVariable v : vars) out.put(v.name(), v.location());
        return out;
    }

    private static Set<String> patchNames(List<StageVariable> vars) {
        return vars.stream().filter(StageVariable::patch).map(StageVariable::name).collect(Collectors.toSet());
    }
}
