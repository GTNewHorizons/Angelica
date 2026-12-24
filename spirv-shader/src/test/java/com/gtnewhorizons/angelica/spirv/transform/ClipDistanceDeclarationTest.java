package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ClipDistanceDeclarationTest {

    private static final String HEADER = "#version 460 core\nlayout(location = 0) in vec3 a_Position;\n";

    private static String clipWrites(int count) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) sb.append("    gl_ClipDistance[").append(i).append("] = a_Position.x + ").append(i).append(".0;\n");
        return sb.toString();
    }

    private static Arguments row(String name, String source, int clipSize, int cullSize, int perVertexDeclarations) {
        return Arguments.of(name, source, clipSize, cullSize, perVertexDeclarations);
    }

    static Stream<Arguments> rows() {
        return Stream.of(
            row("eightConstantPlanes", HEADER + "void main() {\n" + clipWrites(8) + "    gl_Position = vec4(a_Position, 1.0);\n}\n", 8, 0, 1),
            row("threePlanes", HEADER + "void main() {\n" + clipWrites(3) + "    gl_Position = vec4(a_Position, 1.0);\n}\n", 3, 0, 1),
            row("helperFunctionBeforeGlobals", "#version 460 core\nfloat plane(vec3 p) { return p.x + 1.0; }\nlayout(location = 0) in vec3 a_Position;\n"
                + "void main() {\n    gl_ClipDistance[0] = plane(a_Position);\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 1, 0, 1),
            row("sparseHighestIndexSizesBlock", HEADER + "void main() {\n    gl_ClipDistance[5] = 1.0;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 6, 0, 1),
            row("hexIndexSizesBlock", HEADER + "void main() {\n    gl_ClipDistance[0x2] = 1.0;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 3, 0, 1),
            row("noClipWrites", HEADER + "void main() { gl_Position = vec4(a_Position, 1.0); }\n", 1, 1, 0),
            row("alreadyDeclaredBlock", HEADER
                + "out gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; };\n"
                + "void main() {\n" + clipWrites(2) + "    gl_Position = vec4(a_Position, 1.0);\n}\n", 2, 0, 1),
            row("cullDistanceUseUntouched", HEADER + "out float gl_ClipDistance[1];\nout float gl_CullDistance[2];\n"
                + "void main() {\n    gl_ClipDistance[0] = a_Position.x;\n    gl_CullDistance[1] = a_Position.y;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 1, 2, 0),
            row("allEightInALoop", HEADER + "invariant out float gl_ClipDistance[8];\n"
                + "void main() {\n    for (int i = 0; i < gl_ClipDistance.length(); i++) gl_ClipDistance[i] = a_Position.x;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 8, 0, 1),
            row("allEightByAConstantBesideAnotherOutput", HEADER + "const int N = 8;\nout float other[2], gl_ClipDistance[N];\n"
                + "void main() {\n    gl_ClipDistance = float[N](1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0);\n    other[1] = 1.0;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 8, 0, 1),
            row("dynamicIndexUntouched", HEADER + "out float gl_ClipDistance[4];\n"
                + "void main() {\n    for (int i = 0; i < 4; i++) gl_ClipDistance[i] = a_Position.x;\n    gl_Position = vec4(a_Position, 1.0);\n}\n", 4, 1, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void clipDistanceBlockMatchesUse(String name, String source, int clipSize, int cullSize, int perVertexDeclarations) {
        final String transformed = ShaderTransform.applyPrewarmTransformsFull(ShaderTransformChain.SDL_OPTIONS, source, GL20.GL_VERTEX_SHADER, null, null).source();
        assertEquals(perVertexDeclarations, count(transformed, "gl_PerVertex"), transformed);

        final SpirvCompiler.Result r = SpirvCompiler.compile(transformed, Shaderc.shaderc_vertex_shader, name + ".vert", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), r.error());
        assertEquals(clipSize, builtinArraySize(r.spirv(), Spv.SpvBuiltInClipDistance), "ClipDistance size");
        assertEquals(cullSize, builtinArraySize(r.spirv(), Spv.SpvBuiltInCullDistance), "CullDistance size");
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
        return n;
    }

    private static int builtinArraySize(ByteBuffer spirv, int builtin) {
        final IntBuffer words = spirv.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer();
        final Map<Integer, int[]> structs = new HashMap<>();
        final Map<Integer, int[]> arrays = new HashMap<>();
        final Map<Integer, Integer> constants = new HashMap<>();
        final Map<Integer, Integer> memberOf = new HashMap<>();
        for (int at = 5; at < words.limit(); ) {
            final int word = words.get(at);
            final int count = word >>> Spv.SpvWordCountShift;
            final int op = word & Spv.SpvOpCodeMask;
            if (count == 0) break;
            if (op == Spv.SpvOpTypeStruct) {
                final int[] types = new int[count - 2];
                for (int i = 0; i < types.length; i++) types[i] = words.get(at + 2 + i);
                structs.put(words.get(at + 1), types);
            } else if (op == Spv.SpvOpTypeArray) {
                arrays.put(words.get(at + 1), new int[] { words.get(at + 2), words.get(at + 3) });
            } else if (op == Spv.SpvOpConstant && count == 4) {
                constants.put(words.get(at + 2), words.get(at + 3));
            } else if (op == Spv.SpvOpMemberDecorate && words.get(at + 3) == Spv.SpvDecorationBuiltIn && words.get(at + 4) == builtin) {
                memberOf.put(words.get(at + 1), words.get(at + 2));
            }
            at += count;
        }
        for (Map.Entry<Integer, Integer> member : memberOf.entrySet()) {
            final int[] types = structs.get(member.getKey());
            final int[] array = types == null ? null : arrays.get(types[member.getValue()]);
            if (array != null) return constants.get(array[1]);
        }
        return 0;
    }
}
