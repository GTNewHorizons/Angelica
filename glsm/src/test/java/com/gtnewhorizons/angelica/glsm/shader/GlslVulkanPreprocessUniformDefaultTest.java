package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GlslVulkanPreprocessUniformDefaultTest {

    private static int[] floats(float... values) {
        final int[] words = new int[values.length];
        for (int i = 0; i < words.length; i++) words[i] = Float.floatToRawIntBits(values[i]);
        return words;
    }

    private static int[] ints(int... values) {
        return values;
    }

    private record Collected(Map<String, int[]> defaults, String source) {}

    private static Collected collect(String declarations) {
        final String source = "#version 430 core\n" + declarations + "\nvoid main() {}\n";
        final List<Edit> edits = new ArrayList<>();
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source), GL20.GL_FRAGMENT_SHADER, "test", true, true, GlslVulkanPreprocess.INSTANCE_INDEX, edits);
        return new Collected(meta.uniformDefaults(), GlslVulkanPreprocess.applyEdits(source, edits));
    }

    static Stream<Arguments> constants() {
        return Stream.of(
            Arguments.of("uniform float u = 0.25;", floats(0.25f)),
            Arguments.of("uniform float u = 1.0F;", floats(1f)),
            Arguments.of("uniform float u = -1e2;", floats(-100f)),
            Arguments.of("uniform float u = 3;", floats(3f)),
            Arguments.of("uniform float u = 4000000000u;", floats(4000000000f)),
            Arguments.of("uniform int u = -64;", ints(-64)),
            Arguments.of("uniform int u = 0x10;", ints(16)),
            Arguments.of("uniform int u = int(2.9);", ints(2)),
            Arguments.of("uniform uint u = 0xFFFFFFFFu;", ints(-1)),
            Arguments.of("uniform uint u = 7;", ints(7)),
            Arguments.of("uniform bool u = bool(2.5);", ints(1)),
            Arguments.of("uniform vec2 u = vec2(0.5);", floats(0.5f, 0.5f)),
            Arguments.of("uniform vec3 u = vec3(vec2(1, 2), 3u);", floats(1f, 2f, 3f)),
            Arguments.of("uniform vec4 u = -vec4(1.0, 2.0, 3.0, 4.0);", floats(-1f, -2f, -3f, -4f)),
            Arguments.of("uniform vec2 u = vec2(vec3(1.0, 2.0, 3.0));", floats(1f, 2f)),
            Arguments.of("uniform vec2 u = ivec2(1, 2);", floats(1f, 2f)),
            Arguments.of("uniform bvec3 u = bvec3(true, false, 1);", ints(1, 0, 1)),
            Arguments.of("uniform mat2 u = mat2(2.0);", floats(2f, 0f, 0f, 2f)),
            Arguments.of("uniform mat3x2 u = mat3x2(1.0);", floats(1f, 0f, 0f, 1f, 0f, 0f)),
            Arguments.of("uniform mat2x3 u = mat2x3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0);", floats(1f, 2f, 3f, 4f, 5f, 6f)),
            Arguments.of("uniform mat2 u = mat2(vec2(1.0, 2.0), vec2(3.0, 4.0));", floats(1f, 2f, 3f, 4f)),
            Arguments.of("uniform float u[3] = float[](1.0, 2.0, 3.0);", floats(1f, 2f, 3f)),
            Arguments.of("uniform float u[] = float[2](1.0, 2);", floats(1f, 2f)),
            Arguments.of("uniform vec2[2] u = vec2[](vec2(1.0), vec2(2.0, 3.0));", floats(1f, 1f, 2f, 3f)),
            Arguments.of("uniform bool u[2] = bool[](true, false);", ints(1, 0)),
            Arguments.of("const int N = 2; const float HALF = 0.5; uniform vec2 u[N] = vec2[](vec2(HALF), vec2(N, -HALF));", floats(0.5f, 0.5f, 2f, -0.5f)),
            Arguments.of("const float W[2] = float[](1.0, 2.0); uniform float u[2] = W;", floats(1f, 2f)),
            Arguments.of("const int N = 1; uniform float u[N * 2 + 1] = float[](1.0, 2.0, 3.0);", floats(1f, 2f, 3f)),
            Arguments.of("uniform float other = 9.0, u = 1.0;", floats(1f)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constants")
    void constantInitializersAreCollected(String declarations, int[] expected) {
        assertArrayEquals(expected, collect(declarations).defaults.get("u"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "uniform float u = sqrt(4.0);",
        "uniform float u = missing;",
        "const float A = A; uniform float u = A;",
        "uniform float u = 1.0 / 2.0;",
        "uniform float u = true;",
        "uniform float u[2] = { 1.0, 2.0 };",
        "uniform int u = 1.5;",
        "uniform vec3 u = vec3(1.0, 2.0);",
        "uniform float u[3] = float[](1.0, 2.0);",
        "uniform float u[-1] = float[](1.0);",
        "uniform float u = float();",
        "const int N = N; uniform float u[N] = float[](1.0);",
        "uniform mat3 u = mat3(mat2(1.0, 2.0, 3.0, 4.0));",
        "uniform mat2 u = mat2(mat3(1.0));",
        "struct S { float a; }; uniform S u = S(1.0);"
    })
    void otherInitializersAreOnlyRemoved(String declarations) {
        final Collected collected = collect(declarations);
        assertArrayEquals(new int[0], collected.defaults.get("u"));
        assertEquals("#version 430 core\n" + declarations.substring(0, declarations.lastIndexOf(" = ")) + " ;\nvoid main() {}\n", collected.source);
    }

    @Test
    void unsizedArrayTakesTheSizeOfItsInitializer() {
        assertEquals("#version 430 core\nuniform float a[3] ;\nuniform vec2[1] b ;\nvoid main() {}\n", collect("uniform float a[] = float[](1.0, 2.0, 3.0);\nuniform vec2[] b = vec2[](vec2(1.0));").source);
    }

    @Test
    void renamedUniformKeepsItsDefault() {
        assertArrayEquals(floats(2f), collect("uniform float signed = 2.0;").defaults.get(GlslVulkanPreprocess.RESERVED_RENAMED_PREFIX + "signed"));
    }
}
