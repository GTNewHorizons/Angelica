package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.TRIVIAL_FS;
import static com.gtnewhorizons.angelica.glsm.GlTestSupport.TRIVIAL_VS;
import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static com.gtnewhorizons.angelica.glsm.suite.Buf.intBuffer;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.COVER_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Programs.location;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class ProgramSuite extends GlSuite {

    private static final int VERTEX = GL20.GL_VERTEX_SHADER;
    private static final int FRAGMENT = GL20.GL_FRAGMENT_SHADER;
    private static final int VALUE = GL11.GL_INVALID_VALUE;
    private static final int ENUM = GL11.GL_INVALID_ENUM;
    private static final int OPERATION = GL11.GL_INVALID_OPERATION;
    private static final float UNWRITTEN = 12345;

    private static String shows(String declarations, String expression) {
        return declarations + "\nout vec4 color;\nvoid main() { color = " + expression + "; }\n";
    }

    private static String versioned(String source) {
        return "#version 330 core\n" + source;
    }

    private int showing(String declaration, String expression) {
        final int program = programs.link(COVER_VS, shows("uniform " + declaration + ";", expression));
        GLSMPrograms.glUseProgram(program);
        return program;
    }

    private float[] drawn(int program) {
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, 1, 1));
        GLSMRasterizer.glViewport(0, 0, 1, 1);
        Tex.clear(0.5f, 0.5f, 0.5f, 0.5f);
        draw.cover(program);
        return Tex.readFloats(0, 0, 1, 1);
    }

    private static float[] read(int program, int location, int count) {
        final FloatBuffer out = BufferUtils.createFloatBuffer(count);
        for (int i = 0; i < count; i++) out.put(i, UNWRITTEN);
        GLSMPrograms.glGetUniform(program, location, out);
        final float[] values = new float[count];
        for (int i = 0; i < count; i++) values[i] = out.get(i);
        return values;
    }

    private static int readInt(int program, int location) {
        final IntBuffer out = BufferUtils.createIntBuffer(16);
        out.put(0, (int) UNWRITTEN);
        GLSMPrograms.glGetUniform(program, location, out);
        return out.get(0);
    }

    private static void assertError(int expected, String what) {
        GlState.assertError(expected, () -> {}, what);
    }

    private static boolean linked(int program) {
        return GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE;
    }

    private int unlinked(int... shaders) {
        final int program = programs.own(GLSMPrograms.glCreateProgram());
        for (int shader : shaders) GLSMPrograms.glAttachShader(program, shader);
        return program;
    }

    private void failRelink(int program) {
        for (int i = 0; i < 2; i++) {
            final int extra = GlTestSupport.compile(FRAGMENT, TRIVIAL_FS);
            GLSMPrograms.glAttachShader(program, extra);
            GLSMPrograms.glDeleteShader(extra);
        }
        GLSMPrograms.glLinkProgram(program);
        assertFalse(linked(program), "two main functions");
    }

    private static Arguments setter(String name, String declaration, String expression, IntConsumer set, float... expected) {
        return Arguments.of(name, declaration, expression, set, expected);
    }

    static Stream<Arguments> setters() {
        final float[] nine = {1, 2, 3, 4, 5, 6, 7, 8, 9};
        final float[] sixteen = new float[16];
        final float[] transposed = new float[16];
        for (int i = 0; i < 16; i++) {
            sixteen[i] = i + 1;
            transposed[i] = i % 4 * 4 + i / 4 + 1;
        }
        return Stream.of(
            setter("glUniform1f", "float u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1f(at, -3f), -3),
            setter("glUniform2f", "vec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2f(at, 1f, 2f), 1, 2),
            setter("glUniform3f", "vec3 u", "vec4(u, 0)", at -> GLSMPrograms.glUniform3f(at, 1f, 2f, 3f), 1, 2, 3),
            setter("glUniform4f", "vec4 u", "u", at -> GLSMPrograms.glUniform4f(at, 1f, 2f, 3f, 4f), 1, 2, 3, 4),
            setter("glUniform1, floats", "float u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1(at, floats(1f)), 1),
            setter("glUniform2, floats", "vec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2(at, floats(1f, 2f)), 1, 2),
            setter("glUniform3, an array", "vec3 u", "vec4(u, 0)", at -> GLSMPrograms.glUniform3(at, new float[] {1f, 2f, 3f}), 1, 2, 3),
            setter("glUniform4, floats", "vec4 u", "u", at -> GLSMPrograms.glUniform4(at, floats(1f, 2f, 3f, 4f)), 1, 2, 3, 4),
            setter("glUniform4, an array", "vec4 u", "u", at -> GLSMPrograms.glUniform4(at, new float[] {1f, 2f, 3f, 4f}), 1, 2, 3, 4),
            setter("glUniformMatrix2", "mat2 u", "vec4(u[0], u[1])", at -> GLSMPrograms.glUniformMatrix2(at, false, floats(1f, 2f, 3f, 4f)), 1, 2, 3, 4),
            setter("glUniformMatrix3", "mat3 u", "vec4(u[0], u[1].x)", at -> GLSMPrograms.glUniformMatrix3(at, false, floats(nine)), nine),
            setter("glUniformMatrix4", "mat4 u", "u[0]", at -> GLSMPrograms.glUniformMatrix4(at, false, floats(sixteen)), sixteen),
            setter("glUniformMatrix4, transposed", "mat4 u", "u[0]", at -> GLSMPrograms.glUniformMatrix4(at, true, floats(sixteen)), transposed),
            setter("glUniform1i", "int u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1i(at, -7), -7),
            setter("glUniform2i", "ivec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2i(at, 1, 2), 1, 2),
            setter("glUniform3i", "ivec3 u", "vec4(u, 0)", at -> GLSMPrograms.glUniform3i(at, 1, 2, 3), 1, 2, 3),
            setter("glUniform4i", "ivec4 u", "vec4(u)", at -> GLSMPrograms.glUniform4i(at, 1, 2, 3, 4), 1, 2, 3, 4),
            setter("glUniform1, ints", "int u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1(at, intBuffer(5)), 5),
            setter("glUniform2, ints", "ivec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2(at, intBuffer(1, 2)), 1, 2),
            setter("glUniform3, ints", "ivec3 u", "vec4(u, 0)", at -> GLSMPrograms.glUniform3(at, intBuffer(1, 2, 3)), 1, 2, 3),
            setter("glUniform4, ints", "ivec4 u", "vec4(u)", at -> GLSMPrograms.glUniform4(at, intBuffer(1, 2, 3, 4)), 1, 2, 3, 4),
            setter("glUniform3, one float", "vec3 u", "vec4(u, 0)", at -> GLSMPrograms.glUniform3(at, floats(1f)), 0, 0, 0),
            setter("glUniform2, one int", "ivec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2(at, intBuffer(1)), 0, 0),
            setter("a bool from 5", "bool u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1i(at, 5), 1),
            setter("a bool from 0.5", "bool u", "vec4(u, 0, 0, 0)", at -> GLSMPrograms.glUniform1f(at, 0.5f), 1),
            setter("a bvec2 from ints", "bvec2 u", "vec4(u, 0, 0)", at -> GLSMPrograms.glUniform2(at, intBuffer(0, 5)), 0, 1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("setters")
    void aUniformIsSetDrawnAndRead(String name, String declaration, String expression, IntConsumer set, float[] expected) {
        final int program = showing(declaration, expression);
        final int location = location(program, "u");
        set.accept(location);
        assertArrayEquals(Arrays.copyOf(expected, 4), drawn(program), "drawn");
        assertArrayEquals(expected, read(program, location, expected.length), "read as floats");
        assertEquals((int) expected[0], readInt(program, location), "read as an int");
    }

    enum Loose {
        FLOAT("vec4(%s, 0, 0, 0)", 1), VEC2("vec4(%s, 0, 0)", 2), VEC3("vec4(%s, 0)", 3), VEC4("%s", 4), INT("vec4(%s, 0, 0, 0)", 1), BOOL("vec4(%s, 0, 0, 0)", 1), MAT4("%s[3]", 16);

        final String expression;
        final int components;

        Loose(String expression, int components) {
            this.expression = expression;
            this.components = components;
        }

        float value(int index, int component, int round) {
            if (this == INT) return index * 3 - 50 + round * 1000;
            return this == BOOL ? (index / 7 + round) % 2 : index + component * 0.25f + round * 100f;
        }

        void set(int location, int index, int round) {
            final float[] values = new float[components];
            for (int c = 0; c < components; c++) values[c] = value(index, c, round);
            switch (this) {
                case FLOAT -> GLSMPrograms.glUniform1f(location, values[0]);
                case VEC2 -> GLSMPrograms.glUniform2f(location, values[0], values[1]);
                case VEC3 -> GLSMPrograms.glUniform3f(location, values[0], values[1], values[2]);
                case VEC4 -> GLSMPrograms.glUniform4f(location, values[0], values[1], values[2], values[3]);
                case INT, BOOL -> GLSMPrograms.glUniform1i(location, (int) values[0]);
                case MAT4 -> GLSMPrograms.glUniformMatrix4(location, false, floats(values));
            }
        }
    }

    @Test
    void sixtyUniformsOfAllTypesKeepTheirValues() {
        final int count = 60;
        final Loose[] types = Loose.values();
        final StringBuilder declarations = new StringBuilder("out vec4 color;\n");
        final StringBuilder body = new StringBuilder("void main() {\n    int i = int(gl_FragCoord.x);\n");
        for (int i = 0; i < count; i++) {
            final Loose type = types[i % 7];
            declarations.append("uniform ").append(type.name().toLowerCase()).append(" u").append(i).append(";\n");
            body.append("    if (i == ").append(i).append(") color = ").append(type.expression.replace("%s", "u" + i)).append(";\n");
        }
        final int program = programs.link(COVER_VS, declarations.toString() + body + "}\n");
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, count, 1));
        GLSMRasterizer.glViewport(0, 0, count, 1);
        GLSMPrograms.glUseProgram(program);
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < count; i += round == 0 ? 1 : 3) types[i % 7].set(location(program, "u" + i), i, round);
            draw.cover(program);
            final float[] out = Tex.readFloats(0, 0, count, 1);
            for (int i = 0; i < count; i++) {
                final Loose type = types[i % 7];
                for (int c = 0; c < 4; c++) {
                    final float expected = type == Loose.MAT4 ? type.value(i, 12 + c, i % 3 == 0 ? round : 0) : c < type.components ? type.value(i, c, i % 3 == 0 ? round : 0) : 0;
                    assertEquals(expected, out[i * 4 + c], "round " + round + ", " + type + " u" + i + ", component " + c);
                }
            }
        }
    }

    private static float[] element(int first) {
        return new float[] {first, first + 1, first + 2, first + 3};
    }

    private static FloatBuffer elements(int count, int first) {
        final float[] values = new float[count * 4];
        for (int i = 0; i < values.length; i++) values[i] = first + i;
        return floats(values);
    }

    @Test
    void theElementsOfAnArrayAreSetTogetherAndAlone() {
        final int program = showing("vec4 a[8]; uniform vec4 one[1]; uniform ivec4 whole[2]; uniform vec2 pairs[3]; uniform int n[3]; uniform int i",
            "i == -2 ? vec4(pairs[2], n[1], n[2]) : i < 0 ? one[0] : i > 7 ? vec4(whole[i - 8]) : a[i]");
        final int a = location(program, "a");
        final int i = location(program, "i");
        GLSMPrograms.glUniform4(a, elements(8, 100));
        GLSMPrograms.glUniform4f(location(program, "a[3]"), 1f, 2f, 3f, 4f);
        GLSMPrograms.glUniform4(location(program, "a[6]"), elements(4, 200));
        GLSMPrograms.glUniform4(location(program, "one"), elements(2, 300));
        GLSMPrograms.glUniform4i(location(program, "whole"), 5, 6, 7, 8);
        GLSMPrograms.glUniform4i(location(program, "whole[1]"), 9, 10, 11, 12);
        GLSMPrograms.glUniform2(location(program, "pairs"), floats(0f, 0f, 0f, 0f, 1f, 2f));
        GLSMPrograms.glUniform1(location(program, "n"), intBuffer(0, 3, 4));
        assertEquals(List.of(1, GL20.GL_FLOAT_VEC4), activeUniforms(program).get("one[0]"), "an array of one");
        final int[] picks = {2, 3, 5, 6, 7, -1, 8, 9, -2};
        final int[] firsts = {108, 1, 120, 200, 204, 300, 5, 9, 1};
        for (int p = 0; p < picks.length; p++) {
            GLSMPrograms.glUniform1i(i, picks[p]);
            assertArrayEquals(element(firsts[p]), drawn(program), "element " + picks[p]);
        }
        assertArrayEquals(element(1), read(program, location(program, "a[3]"), 4));
        assertArrayEquals(element(108), read(program, location(program, "a[2]"), 4));
        assertEquals(9, readInt(program, location(program, "whole[1]")));
        GLSMPrograms.glUniform4(a, elements(8, 100));
        GLSMPrograms.glUniform1i(i, 3);
        assertArrayEquals(element(112), drawn(program), "all of it again");
    }

    @Test
    void theMembersOfAStructAreSetOneByOne() {
        final int program = programs.link(COVER_VS, shows("struct Inner { bool on; bvec3 mask; vec4 tints[2]; };\nstruct Entry { float scale; Inner inner; };\nuniform Entry entries[2];",
            "entries[1].inner.on && entries[1].inner.mask.y ? entries[1].inner.tints[1] * entries[1].scale + entries[0].inner.tints[1] : vec4(-1)"));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(location(program, "entries[1].scale"), 2f);
        GLSMPrograms.glUniform1i(location(program, "entries[1].inner.on"), 1);
        GLSMPrograms.glUniform3i(location(program, "entries[1].inner.mask"), 0, 1, 0);
        GLSMPrograms.glUniform4f(location(program, "entries[0].inner.tints[1]"), 1f, 1f, 1f, 1f);
        GLSMPrograms.glUniform4f(location(program, "entries[1].inner.tints[1]"), 1f, 2f, 3f, 4f);
        assertArrayEquals(new float[] {3, 5, 7, 9}, drawn(program));
        final Map<String, List<Integer>> active = activeUniforms(program);
        assertEquals(List.of(1, GL20.GL_BOOL), active.get("entries[1].inner.on"), () -> active.toString());
        assertEquals(List.of(1, GL20.GL_BOOL_VEC3), active.get("entries[1].inner.mask"), () -> active.toString());
        assertEquals(List.of(2, GL20.GL_FLOAT_VEC4), active.get("entries[1].inner.tints[0]"), () -> active.toString());
    }

    @Test
    void anElementPastTheArrayOfOneStageIsThatOfTheOther() {
        final int program = programs.link("uniform float a[];\n" + COVER_VS.replace("0.0, 1.0)", "a[0], 1.0)"), shows("uniform float a[8];", "vec4(a[0], a[7], 0, 0)"));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(location(program, "a[7]"), 0.5f);
        assertArrayEquals(new float[] {0, 0.5f, 0, 0}, drawn(program));
        assertArrayEquals(new float[] {0.5f}, read(program, location(program, "a[7]"), 1), "read");
    }

    private static Arguments mismatch(String name, int expected, String declaration, String expression, IntConsumer set) {
        return Arguments.of(name, expected, declaration, expression, set);
    }

    static Stream<Arguments> mismatches() {
        final String sampled = "texture(u, vec2(0.0))";
        return Stream.of(
            mismatch("a float from an int", OPERATION, "float u", "vec4(u)", at -> GLSMPrograms.glUniform1i(at, 1)),
            mismatch("a vec3 from two", OPERATION, "vec3 u", "vec4(u, 0.0)", at -> GLSMPrograms.glUniform2f(at, 1f, 2f)),
            mismatch("two floats for one", OPERATION, "float u", "vec4(u)", at -> GLSMPrograms.glUniform1(at, floats(1f, 2f))),
            mismatch("two bvec2 for one", OPERATION, "bvec2 u", "vec4(u, u)", at -> GLSMPrograms.glUniform2(at, intBuffer(1, 0, 1, 0))),
            mismatch("a mat4 from a vector", OPERATION, "mat4 u", "u[0]", at -> GLSMPrograms.glUniform4f(at, 1f, 2f, 3f, 4f)),
            mismatch("a mat4 from a mat3", OPERATION, "mat4 u", "u[0]", at -> GLSMPrograms.glUniformMatrix3(at, false, floats(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f))),
            mismatch("a vec3 from a mat3", OPERATION, "vec3 u", "vec4(u, 0.0)", at -> GLSMPrograms.glUniformMatrix3(at, false, floats(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f))),
            mismatch("two mat2 for one", OPERATION, "mat2 u", "vec4(u[0], u[1])", at -> GLSMPrograms.glUniformMatrix2(at, false, floats(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f))),
            mismatch("a location past the last one", OPERATION, "float u", "vec4(u)", at -> GLSMPrograms.glUniform1f(at + 1000, 1f)),
            mismatch("a location of -2", OPERATION, "float u", "vec4(u)", at -> GLSMPrograms.glUniform1f(-2, 1f)),
            mismatch("two units for one sampler", OPERATION, "sampler2D u", sampled, at -> GLSMPrograms.glUniform1(at, intBuffer(1, 2))),
            mismatch("a sampler from two ints", OPERATION, "sampler2D u", sampled, at -> GLSMPrograms.glUniform2(at, intBuffer(1, 2))),
            mismatch("a sampler from a float", OPERATION, "sampler2D u", sampled, at -> GLSMPrograms.glUniform1f(at, 1f)),
            mismatch("a sampler past the last unit", VALUE, "sampler2D u", sampled, at -> GLSMPrograms.glUniform1i(at, GLSMQueries.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS))),
            mismatch("a sampler on unit -1", VALUE, "sampler2D u", sampled, at -> GLSMPrograms.glUniform1i(at, -1)),
            mismatch("one of two samplers on unit -1", VALUE, "sampler2D u[2]", "texture(u[0], vec2(0.0)) + texture(u[1], vec2(0.0))", at -> GLSMPrograms.glUniform1(at, intBuffer(1, -1))),
            mismatch("one of two samplers past the last unit", VALUE, "sampler2D u[2]", "texture(u[0], vec2(0.0)) + texture(u[1], vec2(0.0))",
                at -> GLSMPrograms.glUniform1(at, intBuffer(1, GLSMQueries.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mismatches")
    void aValueThatDoesNotFitIsRefused(String name, int expected, String declaration, String expression, IntConsumer set) {
        final int location = location(showing(declaration, expression), "u");
        GlState.assertError(expected, () -> set.accept(location), name);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mismatches")
    void aValueThatDoesNotFitChangesNothing(String name, int expected, String declaration, String expression, IntConsumer set) {
        final int program = showing(declaration, expression);
        set.accept(location(program, "u"));
        GlState.takeError();
        assertEquals(0, readInt(program, location(program, "u")));
    }

    @Test
    void theLastUnitAndNoLocationAreAllowed() {
        final int last = GLSMQueries.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1;
        final int program = showing("sampler2D u", "texture(u, vec2(0.0))");
        GLSMPrograms.glUniform1i(location(program, "u"), last);
        GLSMPrograms.glUniform1i(-1, 1);
        GLSMPrograms.glUniform1f(-1, 1f);
        GLSMPrograms.glUniform4(-1, floats(1f, 2f, 3f, 4f));
        GLSMPrograms.glUniform4(-1, new float[4]);
        GLSMPrograms.glUniform1(-1, intBuffer(1));
        GLSMPrograms.glUniformMatrix2(-1, false, floats(1f, 2f, 3f, 4f));
        assertEquals(last, readInt(program, location(program, "u")));
    }

    @Test
    void anImageUnitHasALimitOfItsOwn() {
        require(Need.COMPUTE);
        final int program = programs.compute("layout(local_size_x = 1) in;\nlayout(rgba8) uniform image2D u;\nvoid main() { imageStore(u, ivec2(0), vec4(1)); }\n");
        final int units = GLSMQueries.glGetInteger(GL42.GL_MAX_IMAGE_UNITS);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(location(program, "u"), units - 1);
        assertError(GL11.GL_NO_ERROR, "the last unit");
        GlState.assertError(VALUE, () -> GLSMPrograms.glUniform1i(location(program, "u"), units), "one more");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"u", "u\0"})
    void aNameIsFoundAsBytes(String name) {
        final int program = showing("float u", "vec4(u)");
        final ByteBuffer bytes = Buf.direct(name.getBytes(StandardCharsets.US_ASCII));
        assertNotEquals(-1, location(program, "u"));
        assertEquals(location(program, "u"), GLSMPrograms.glGetUniformLocation(program, bytes));
    }

    @Test
    void anExplicitLocationIsTheOneOfTheUniform() {
        require(Need.GL_43);
        final int program = programs.link(COVER_VS, "#version 430 core\n" + shows("layout(location = 5) uniform float e;", "vec4(e)"));
        assertEquals(5, location(program, "e"));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(5, 3f);
        assertArrayEquals(new float[] {3, 3, 3, 3}, drawn(program));
        assertArrayEquals(new float[] {3}, read(program, 5, 1));
    }

    private static final String TINT = "uniform vec4 tint = vec4(0.2, 0.4, 0.6, 1.0);\n";
    private static final String TINTED = shows(TINT + "uniform float scale = 1.0;\nuniform bool on = true;\nuniform vec3 shift;", "on ? vec4(tint.rgb * scale + shift, tint.a) : vec4(1.0)");
    private static final float[] DEFAULT = {0.2f, 0.4f, 0.6f, 1f};

    static Stream<Arguments> defaults() {
        final String passing = TINT + "out vec4 passed;\n" + COVER_VS.replace("{ ", "{ passed = tint; ");
        final String samplers = IntStream.range(0, 16).mapToObj(i -> "uniform sampler2D t" + i + ";\n").collect(Collectors.joining());
        final String sum = IntStream.range(0, 16).mapToObj(i -> " + 0.0 * texelFetch(t" + i + ", ivec2(0), 0)").collect(Collectors.joining());
        return Stream.of(
            Arguments.of("scalar, vector and bool", COVER_VS, TINTED),
            Arguments.of("array", COVER_VS, shows("uniform float w[3] = float[](0.2, 0.4, 0.6);", "vec4(w[0], w[1], w[2], 1.0)")),
            Arguments.of("matrix", COVER_VS, shows("uniform mat2x3 m = mat2x3(1.0, 1.0, 1.0, 0.2, 0.4, 0.6);", "vec4(m[1], 1.0)")),
            Arguments.of("both stages", passing, shows(TINT + "in vec4 passed;", "vec4(tint.rg, passed.ba)")),
            Arguments.of("vertex shader only", passing, shows("uniform vec4 tint;\nin vec4 passed;", "vec4(tint.rg, passed.ba)")),
            Arguments.of("all samplers", COVER_VS, shows(TINT + samplers, "tint" + sum)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("defaults")
    void aUniformThatWasNeverSetHasItsDefault(String name, String vertex, String fragment) {
        tex.black(GL11.GL_RGBA8, 1, 1);
        assertArrayEquals(DEFAULT, drawn(programs.link(vertex, fragment)), 1e-6f);
    }

    @Test
    void oneElementIsSetAndTheOthersKeepTheirDefault() {
        final int program = showing("float w[3] = float[](0.2, 0.4, 0.6)", "vec4(w[0], w[1], w[2], 1.0)");
        GLSMPrograms.glUniform1f(location(program, "w[1]"), 0f);
        assertArrayEquals(new float[] {0.2f, 0, 0.6f, 1}, drawn(program), 1e-6f);
    }

    @Test
    void theShaderOfALogicOpKeepsTheDefaults() {
        final Draw.Target target = draw.target();
        Tex.clear(Tex.WHITE);
        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        GLSMBlend.glLogicOp(GL11.GL_XOR);
        draw.cover(programs.link(COVER_VS, TINTED));
        Tex.assertAll(~Tex.rgba(51, 102, 153, 255), target.read(), "xor with white");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"vertex", "vertex with a return", "evaluation", "geometry"})
    void theShaderThatWritesDepthKeepsTheDefaults(String stage) {
        if (stage.equals("evaluation")) require(Need.TESSELLATION);
        if (stage.equals("geometry")) require(Need.GEOMETRY);
        draw.target();
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
        final String z = "uniform float z = 0.5;\n";
        final String vertex = z + COVER_VS.replace("0.0, 1.0)", "z, 1.0)");
        draw.array();
        GLSMPrograms.glUseProgram(switch (stage) {
            case "evaluation" -> programs.link(COVER_VS, null, "layout(triangles) in;\n" + z
                + "void main() { gl_Position = vec4((gl_TessCoord.x * gl_in[0].gl_Position + gl_TessCoord.y * gl_in[1].gl_Position + gl_TessCoord.z * gl_in[2].gl_Position).xy, z, 1.0); }\n", null, TRIVIAL_FS);
            case "geometry" -> programs.link(COVER_VS, "layout(triangles) in;\nlayout(triangle_strip, max_vertices = 3) out;\n" + z
                + "void main() { for (int i = 0; i < 3; i++) { gl_Position = vec4(gl_in[i].gl_Position.xy, z, 1.0); EmitVertex(); } }\n", TRIVIAL_FS);
            case "vertex with a return" -> programs.link(vertex.replace("; }", "; if (z > -2.0) return; gl_Position = vec4(0.0); }"), TRIVIAL_FS);
            default -> programs.link(vertex, TRIVIAL_FS);
        });
        GLSMDraws.glDrawArrays(stage.equals("evaluation") ? GL40.GL_PATCHES : GL11.GL_TRIANGLES, 0, 3);
        assertEquals(0.75f, Tex.readDepth(3, 3, 1, 1)[0], 1e-3f);
    }

    @Test
    void anotherLinkBringsTheDefaultsBack() {
        final int program = programs.link(COVER_VS, TINTED);
        final int tint = location(program, "tint");
        assertArrayEquals(DEFAULT, read(program, tint, 4));
        assertArrayEquals(new float[] {1}, read(program, location(program, "on"), 1));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform4f(tint, 1f, 0f, 0f, 1f);
        GLSMPrograms.glUniform1f(location(program, "scale"), 0f);
        GLSMPrograms.glUniform3f(location(program, "shift"), 0f, 1f, 0f);
        assertArrayEquals(new float[] {0, 1, 0, 1}, drawn(program), "what was set");
        relink(program, VERTEX, versioned(COVER_VS), FRAGMENT, versioned(TINTED));
        assertArrayEquals(DEFAULT, read(program, location(program, "tint"), 4));
        assertArrayEquals(DEFAULT, drawn(program), 1e-6f, "after the second link");
    }

    private static void relink(int program, Object... typesAndSources) {
        final IntBuffer count = BufferUtils.createIntBuffer(1);
        final IntBuffer names = BufferUtils.createIntBuffer(8);
        GLSMPrograms.glGetAttachedShaders(program, count, names);
        for (int i = 0; i < count.get(0); i++) GLSMPrograms.glDetachShader(program, names.get(i));
        for (int i = 0; i < typesAndSources.length; i += 2) {
            final int shader = GlTestSupport.compile((int) typesAndSources[i], (String) typesAndSources[i + 1]);
            GLSMPrograms.glAttachShader(program, shader);
            GLSMPrograms.glDeleteShader(shader);
        }
        GLSMPrograms.glLinkProgram(program);
        assertTrue(linked(program), () -> GLSMPrograms.glGetProgramInfoLog(program, 4096));
    }

    @Test
    void differentDefaultsInTwoStagesFailTheLink() {
        final int program = unlinked(GlTestSupport.compile(VERTEX, versioned("uniform float u = 1.0;\nvoid main() { gl_Position = vec4(u); }\n")),
            GlTestSupport.compile(FRAGMENT, versioned(shows("uniform float u = 2.0;", "vec4(u)"))));
        GLSMPrograms.glLinkProgram(program);
        assertFalse(linked(program));
    }

    private static final String RICH_VS = versioned("""
        in vec3 position;
        in mat3 basis;
        in vec2 unused;
        uniform mat4 mvp;
        uniform float weights[3];
        uniform float lone[1];
        uniform bvec2 flags;
        uniform float idle;
        layout(std140) uniform Camera { mat4 view; };
        layout(std140) uniform Bones { vec4 bone[4]; } bones[2];
        void main() {
            gl_Position = mvp * view * vec4(basis * position, weights[2] + lone[0] + (flags.x ? 1.0 : 0.0)) + bones[0].bone[0] + bones[1].bone[1];
        }
        """);
    private static final String RICH_FS = versioned(shows("uniform sampler2D albedo;\nuniform samplerCube sky;\nuniform sampler2DShadow shadows[2];",
        "texture(albedo, vec2(0)) + texture(sky, vec3(1)) + texture(shadows[0], vec3(0)) + texture(shadows[1], vec3(0))"));
    private static final String ARRAYS_VS = "in vec2 offsets[3];\nin mat2 frames[2];\nvoid main() { gl_Position = vec4(offsets[0] + offsets[2] + frames[1] * offsets[1], 0, 1); }\n";
    private static final String GEOMETRY = "void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); }\n";
    private static final String EVALUATION = "void main() { gl_Position = gl_in[0].gl_Position; }\n";
    private static final String CONTROL = "layout(vertices = 4) out;\nvoid main() { gl_TessLevelOuter[0] = 1.0; gl_out[gl_InvocationID].gl_Position = gl_in[0].gl_Position; }\n";
    private static final String GROUPS = "layout(local_size_x = 8, local_size_y = 4) in;\nlayout(rgba8) uniform image2D target;\nlayout(r32ui) uniform uimage2DArray layers;\n"
        + "void main() { imageStore(target, ivec2(0), vec4(1)); imageStore(layers, ivec3(0), uvec4(1)); }\n";

    private interface ActiveQuery {
        void get(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name);
    }

    private static Map<String, List<Integer>> active(int program, int count, ActiveQuery query) {
        final Map<String, List<Integer>> out = new TreeMap<>();
        for (int i = 0, n = GLSMPrograms.glGetProgrami(program, count); i < n; i++) {
            final IntBuffer length = BufferUtils.createIntBuffer(1);
            final IntBuffer size = BufferUtils.createIntBuffer(1);
            final IntBuffer type = BufferUtils.createIntBuffer(1);
            final ByteBuffer name = BufferUtils.createByteBuffer(256);
            query.get(program, i, length, size, type, name);
            out.put(new String(Buf.bytes(name), 0, length.get(0), StandardCharsets.US_ASCII), List.of(size.get(0), type.get(0)));
        }
        return out;
    }

    private static Map<String, List<Integer>> activeUniforms(int program) {
        final Map<String, List<Integer>> uniforms = active(program, GL20.GL_ACTIVE_UNIFORMS, GLSMPrograms::glGetActiveUniform);
        final Map<String, List<Integer>> asStrings = new TreeMap<>();
        for (int i = 0; i < uniforms.size(); i++) {
            final IntBuffer sizeAndType = BufferUtils.createIntBuffer(2);
            asStrings.put(RenderSystem.getActiveUniform(program, i, 128, sizeAndType), List.of(sizeAndType.get(0), sizeAndType.get(1)));
        }
        assertEquals(uniforms, asStrings, "with the name as a String");
        return uniforms;
    }

    private static Map<String, List<Integer>> activeAttributes(int program) {
        return active(program, GL20.GL_ACTIVE_ATTRIBUTES, GLSMPrograms::glGetActiveAttrib);
    }

    private static List<Integer> places(ToIntFunction<String> place, String... names) {
        final int first = place.applyAsInt(names[0]);
        return Arrays.stream(names).map(name -> place.applyAsInt(name) < 0 ? -1 : place.applyAsInt(name) - first).collect(Collectors.toList());
    }

    private static List<Integer> uniforms(int program, String... names) {
        return places(name -> location(program, name), names);
    }

    private static List<Integer> attributes(int program, String... names) {
        return places(name -> GLSMPrograms.glGetAttribLocation(program, name), names);
    }

    // LWJGL 2 has the values of GL_ARB_geometry_shader4 for these names of GL 3.2.
    private static final int GEOMETRY_VERTICES_OUT = 0x8916;
    private static final int GEOMETRY_INPUT_TYPE = 0x8917;
    private static final int GEOMETRY_OUTPUT_TYPE = 0x8918;

    private static List<Integer> answers(int program, int... names) {
        return Arrays.stream(names).mapToObj(name -> GLSMPrograms.glGetProgrami(program, name)).collect(Collectors.toList());
    }

    private static Arguments query(String name, Need need, ToIntFunction<Programs> link, IntFunction<Object> ask, Object expected) {
        return Arguments.of(name, need, link, ask, expected);
    }

    private static Arguments rich(String name, IntFunction<Object> ask, Object expected) {
        return query(name, null, p -> p.link(RICH_VS, RICH_FS), ask, expected);
    }

    static Stream<Arguments> queries() {
        return Stream.of(
            rich("uniforms", ProgramSuite::activeUniforms, Map.ofEntries(
                Map.entry("mvp", List.of(1, GL20.GL_FLOAT_MAT4)), Map.entry("weights[0]", List.of(3, GL11.GL_FLOAT)), Map.entry("lone[0]", List.of(1, GL11.GL_FLOAT)),
                Map.entry("flags", List.of(1, GL20.GL_BOOL_VEC2)), Map.entry("view", List.of(1, GL20.GL_FLOAT_MAT4)), Map.entry("Bones.bone[0]", List.of(4, GL20.GL_FLOAT_VEC4)),
                Map.entry("albedo", List.of(1, GL20.GL_SAMPLER_2D)), Map.entry("sky", List.of(1, GL20.GL_SAMPLER_CUBE)), Map.entry("shadows[0]", List.of(2, GL20.GL_SAMPLER_2D_SHADOW)))),
            query("types of values", null, p -> p.link(TRIVIAL_VS, shows("uniform ivec3 i;\nuniform uvec4 u;\nuniform mat3x4 m;", "vec4(i, 0) + vec4(u) + m[0]")), ProgramSuite::activeUniforms,
                Map.of("i", List.of(1, GL20.GL_INT_VEC3), "u", List.of(1, GL30.GL_UNSIGNED_INT_VEC4), "m", List.of(1, GL21.GL_FLOAT_MAT3x4))),
            query("types of samplers", null, p -> p.link(TRIVIAL_VS, shows("uniform sampler2DArrayShadow s;\nuniform usampler3D u;", "vec4(texture(s, vec4(0.0))) + vec4(texture(u, vec3(0.0)))")), ProgramSuite::activeUniforms,
                Map.of("s", List.of(1, GL30.GL_SAMPLER_2D_ARRAY_SHADOW), "u", List.of(1, GL30.GL_UNSIGNED_INT_SAMPLER_3D))),
            query("names that Vulkan reserves", null, p -> p.link(TRIVIAL_VS, "uniform float new;\nuniform sampler2D sampler;\nout vec4 color;\nvoid main() { color = texture(sampler, vec2(0.0)) * new; }\n"), ProgramSuite::activeUniforms,
                Map.of("new", List.of(1, GL11.GL_FLOAT), "sampler", List.of(1, GL20.GL_SAMPLER_2D))),
            rich("locations of elements", p -> uniforms(p, "weights", "weights[0]", "weights[2]", "weights[3]", "weights[-1]", "weights[01]"), List.of(0, 0, 2, -1, -1, -1)),
            rich("locations of an array of one", p -> uniforms(p, "lone", "lone[0]"), List.of(0, 0)),
            rich("locations of a sampler array", p -> uniforms(p, "shadows", "shadows[1]"), List.of(0, 1)),
            rich("names without a location", p -> uniforms(p, "nothing", "idle", "view", "Bones.bone"), List.of(-1, -1, -1, -1)),
            query("locations that nothing reads", Need.GL_43, p -> p.link("uniform float used;\nvoid main() { gl_Position = vec4(used); }\n", "#version 430 core\nlayout(location = 0) uniform sampler2D idle[2];\nout vec4 color;\nvec4 uncalled() { return texture(idle[1], vec2(0.0)); }\nvoid main() { color = vec4(1.0); }\n"),
                p -> location(p, "used") >= 2, true),
            rich("attributes", ProgramSuite::activeAttributes, Map.of("position", List.of(1, GL20.GL_FLOAT_VEC3), "basis", List.of(1, GL20.GL_FLOAT_MAT3))),
            rich("an attribute nothing reads", p -> GLSMPrograms.glGetAttribLocation(p, "unused"), -1),
            rich("blocks", p -> answers(p, GL31.GL_ACTIVE_UNIFORM_BLOCKS, GL31.GL_ACTIVE_UNIFORM_BLOCK_MAX_NAME_LENGTH), List.of(3, "Bones[0]".length() + 1)),
            rich("blocks by name", p -> places(name -> GLSMPrograms.glGetUniformBlockIndex(p, name), "Bones", "Bones[0]", "Bones[1]", "view"), List.of(0, 0, 1, -1)),
            query("attribute arrays", null, p -> p.link(ARRAYS_VS, TRIVIAL_FS), ProgramSuite::activeAttributes, Map.of("offsets[0]", List.of(3, GL20.GL_FLOAT_VEC2), "frames[0]", List.of(2, GL20.GL_FLOAT_MAT2))),
            query("a location for each element", null, p -> p.link(ARRAYS_VS, TRIVIAL_FS), p -> attributes(p, "offsets", "offsets[2]"), List.of(0, 2)),
            query("a location for each column", null, p -> p.link(ARRAYS_VS, TRIVIAL_FS), p -> attributes(p, "frames", "frames[1]"), List.of(0, 2)),
            query("images", Need.COMPUTE, p -> p.compute(GROUPS), ProgramSuite::activeUniforms, Map.of("target", List.of(1, GL42.GL_IMAGE_2D), "layers", List.of(1, GL42.GL_UNSIGNED_INT_IMAGE_2D_ARRAY))),
            query("group size", Need.COMPUTE, p -> p.compute(GROUPS), p -> {
                final IntBuffer size = BufferUtils.createIntBuffer(3);
                RenderSystem.getProgramiv(p, GL43.GL_COMPUTE_WORK_GROUP_SIZE, size);
                return List.of(size.get(0), size.get(1), size.get(2));
            }, List.of(8, 4, 1)),
            query("tessellation", Need.TESSELLATION, p -> p.link(TRIVIAL_VS, CONTROL, "layout(quads, fractional_odd_spacing, cw) in;\n" + EVALUATION, null, TRIVIAL_FS),
                p -> answers(p, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, GL40.GL_TESS_GEN_MODE, GL40.GL_TESS_GEN_SPACING, GL40.GL_TESS_GEN_VERTEX_ORDER, GL40.GL_TESS_GEN_POINT_MODE),
                List.of(4, GL11.GL_QUADS, GL40.GL_FRACTIONAL_ODD, GL11.GL_CW, GL11.GL_FALSE)),
            query("tessellation by default", Need.TESSELLATION, p -> p.link(TRIVIAL_VS, null, "layout(triangles) in;\n" + EVALUATION, null, TRIVIAL_FS),
                p -> answers(p, GL40.GL_TESS_GEN_MODE, GL40.GL_TESS_GEN_SPACING, GL40.GL_TESS_GEN_VERTEX_ORDER, GL40.GL_TESS_GEN_POINT_MODE), List.of(GL11.GL_TRIANGLES, GL11.GL_EQUAL, GL11.GL_CCW, GL11.GL_FALSE)),
            query("geometry", Need.GEOMETRY, p -> p.link(TRIVIAL_VS, "layout(lines_adjacency) in;\nlayout(line_strip, max_vertices = 5) out;\n" + GEOMETRY, TRIVIAL_FS),
                p -> answers(p, GEOMETRY_INPUT_TYPE, GEOMETRY_OUTPUT_TYPE, GEOMETRY_VERTICES_OUT, GL30.GL_TRANSFORM_FEEDBACK_VARYINGS), List.of(GL32.GL_LINES_ADJACENCY, GL11.GL_LINE_STRIP, 5, 0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("queries")
    void aProgramAnswersFromItsShaders(String name, Need need, ToIntFunction<Programs> link, IntFunction<Object> ask, Object expected) {
        if (need != null) require(need);
        assertEquals(expected, ask.apply(link.applyAsInt(programs)));
    }

    private interface Call {
        void on(int shader, int unlinked, int linked);
    }

    private static Arguments error(String name, int expected, Call call) {
        return Arguments.of(name, expected, call);
    }

    private static Arguments withoutStage(String name, int pname) {
        return error(name + " without the stage", OPERATION, (s, u, p) -> {
            if (pname == GL43.GL_COMPUTE_WORK_GROUP_SIZE) require(Need.COMPUTE);
            final IntBuffer out = intBuffer(7, 7, 7);
            RenderSystem.getProgramiv(p, pname, out);
            assertEquals(7, out.get(0));
        });
    }

    static Stream<Arguments> errors() {
        final int unknown = 999_999;
        return Stream.of(
            error("link a shader", OPERATION, (s, u, p) -> GLSMPrograms.glLinkProgram(s)),
            error("compile a program", OPERATION, (s, u, p) -> GLSMPrograms.glCompileShader(p)),
            error("create an unknown kind of shader", ENUM, (s, u, p) -> assertEquals(0, GLSMPrograms.glCreateShader(GL11.GL_TRIANGLES))),
            error("detach a shader that is not attached", OPERATION, (s, u, p) -> GLSMPrograms.glDetachShader(u, s)),
            error("detach an unknown shader", VALUE, (s, u, p) -> GLSMPrograms.glDetachShader(u, unknown)),
            error("attach a shader twice", OPERATION, (s, u, p) -> {
                GLSMPrograms.glAttachShader(u, s);
                assertError(GL11.GL_NO_ERROR, "once");
                GLSMPrograms.glAttachShader(u, s);
            }),
            error("unknown program parameter", ENUM, (s, u, p) -> GLSMPrograms.glGetProgrami(p, GL11.GL_TRIANGLES)),
            error("unknown shader parameter", ENUM, (s, u, p) -> GLSMPrograms.glGetShaderi(s, GL11.GL_TRIANGLES)),
            error("attribute past the last location", VALUE, (s, u, p) -> GLSMPrograms.glBindAttribLocation(u, GLSMQueries.glGetInteger(GL20.GL_MAX_VERTEX_ATTRIBS), "position")),
            error("location of a built-in attribute", OPERATION, (s, u, p) -> GLSMPrograms.glBindAttribLocation(u, 0, "gl_Vertex")),
            error("color number of a built-in output", OPERATION, (s, u, p) -> GLSMPrograms.glBindFragDataLocation(u, 0, "gl_FragColor")),
            error("uniform location without a link", OPERATION, (s, u, p) -> assertEquals(-1, location(u, "mvp"))),
            error("uniform value without a link", OPERATION, (s, u, p) -> assertArrayEquals(new float[] {UNWRITTEN}, read(u, 0, 1))),
            error("attribute location without a link", OPERATION, (s, u, p) -> assertEquals(-1, GLSMPrograms.glGetAttribLocation(u, "position"))),
            error("binding of a block without a link", VALUE, (s, u, p) -> GLSMPrograms.glUniformBlockBinding(u, 0, 0)),
            error("binding of an unknown block", VALUE, (s, u, p) -> GLSMPrograms.glUniformBlockBinding(p, 3, 0)),
            error("negative block binding", VALUE, (s, u, p) -> GLSMPrograms.glUniformBlockBinding(p, 0, -1)),
            error("block binding past the last", VALUE, (s, u, p) -> GLSMPrograms.glUniformBlockBinding(p, 0, GLSMQueries.glGetInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS))),
            withoutStage("group size", GL43.GL_COMPUTE_WORK_GROUP_SIZE),
            withoutStage("geometry vertices", GEOMETRY_VERTICES_OUT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void aBadCallIsRefused(String name, int expected, Call call) {
        final int shader = GlTestSupport.compile(VERTEX, TRIVIAL_VS);
        final int unlinked = unlinked();
        final int linked = programs.link(RICH_VS, RICH_FS);
        GlState.assertError(expected, () -> call.on(shader, unlinked, linked), name);
        GLSMPrograms.glDeleteShader(shader);
    }

    @Test
    void aProgramThatDidNotLinkIsNotUsed() {
        final int current = showing("float k", "vec4(k)");
        final int failed = programs.link(TRIVIAL_VS, TRIVIAL_FS);
        failRelink(failed);
        for (int program : new int[] {unlinked(), failed}) {
            GlState.assertError(OPERATION, () -> GLSMPrograms.glUseProgram(program), "program " + program);
            assertEquals(current, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        }
    }

    @Test
    void aFailedRelinkLeavesTheProgramInUse() {
        final int program = programs.link(COVER_VS.replace("{ ", "{ id = gl_VertexID; ").replace("void", "flat out int id;\nvoid"), shows("flat in int id;\nuniform float k = 1.0;", "vec4(k + float(id))"));
        GLSMPrograms.glUseProgram(program);
        failRelink(program);
        assertEquals(program, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        assertArrayEquals(new float[] {3, 3, 3, 3}, drawn(program));
    }

    @Test
    void theUniformsOfAFailedRelinkAreGone() {
        final int program = showing("float k", "vec4(k)");
        final int location = location(program, "k");
        failRelink(program);
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
        GlState.assertError(OPERATION, () -> assertEquals(-1, location(program, "k")), "location");
        GlState.assertError(OPERATION, () -> assertArrayEquals(new float[] {UNWRITTEN}, read(program, location, 1)), "value");
        for (int at : new int[] {location, -1}) {
            GlState.assertError(OPERATION, () -> GLSMPrograms.glUniform1f(at, 1f), "a float at " + at);
            GlState.assertError(OPERATION, () -> GLSMPrograms.glUniform1i(at, 1), "an int at " + at);
        }
    }

    @Test
    void anotherLinkTakesTheNewShaders() {
        final int program = showing("float k", "vec4(k)");
        GLSMPrograms.glUniform1f(location(program, "k"), 3f);
        assertArrayEquals(new float[] {3, 3, 3, 3}, drawn(program));
        GLSMPrograms.glUseProgram(program);
        relink(program, VERTEX, versioned(COVER_VS), FRAGMENT, versioned(shows("uniform float k;\nuniform float l;", "vec4(k, 1, l, 1)")));
        assertEquals(2, GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
        assertArrayEquals(new float[] {0, 1, 0, 1}, drawn(program));
    }

    @Test
    void aBoundAttributeLocationTakesEffectAtTheLink() {
        final String vertex = versioned("in vec3 position;\nin mat3 basis;\nvoid main() { gl_Position = vec4(basis * position, 1.0); }\n");
        final int program = programs.link(vertex, TRIVIAL_FS);
        GLSMPrograms.glBindAttribLocation(program, 7, "position");
        GLSMPrograms.glBindAttribLocation(program, 2, "basis");
        relink(program, VERTEX, vertex, FRAGMENT, TRIVIAL_FS);
        assertEquals(7, GLSMPrograms.glGetAttribLocation(program, "position"));
        assertEquals(2, GLSMPrograms.glGetAttribLocation(program, "basis"));
    }

    @Test
    void aShaderTellsItsKindItsSourceAndItsProgram() {
        final int shader = GLSMPrograms.glCreateShader(VERTEX);
        GLSMPrograms.glShaderSource(shader, TRIVIAL_VS);
        final int program = unlinked(shader);
        final IntBuffer count = BufferUtils.createIntBuffer(1);
        final IntBuffer attached = BufferUtils.createIntBuffer(4);
        GLSMPrograms.glGetAttachedShaders(program, count, attached);
        assertEquals(List.of(1, shader), List.of(count.get(0), attached.get(0)));
        assertEquals(VERTEX, GLSMPrograms.glGetShaderi(shader, GL20.GL_SHADER_TYPE));
        assertEquals(TRIVIAL_VS.length() + 1, GLSMPrograms.glGetShaderi(shader, GL20.GL_SHADER_SOURCE_LENGTH));
        assertEquals(TRIVIAL_VS, GLSMPrograms.glGetShaderSource(shader, 4096));
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetShaderi(shader, GL20.GL_DELETE_STATUS));
        GLSMPrograms.glDeleteShader(shader);
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetShaderi(shader, GL20.GL_DELETE_STATUS), "still attached");
        GLSMPrograms.glDetachShader(program, shader);
        assertFalse(GLSMPrograms.glIsShader(shader), "attached no more");
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS));
    }

    @Test
    void aSourceIsCutToTheBuffer() {
        final int shader = GLSMPrograms.glCreateShader(VERTEX);
        GLSMPrograms.glShaderSource(shader, TRIVIAL_VS);
        final String cut = GLSMPrograms.glGetShaderSource(shader, 5);
        GLSMPrograms.glDeleteShader(shader);
        assertEquals("#ver", cut);
    }

    @Test
    void theLengthOfALogCountsItsEnd() {
        final int bad = GLSMPrograms.glCreateShader(FRAGMENT);
        assertEquals(0, GLSMPrograms.glGetShaderi(bad, GL20.GL_INFO_LOG_LENGTH), "before the compile");
        GLSMPrograms.glShaderSource(bad, "#version 330 core\nvoid main() { undefinedCall(); }\n");
        GLSMPrograms.glCompileShader(bad);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetShaderi(bad, GL20.GL_COMPILE_STATUS));
        assertFalse(GLSMPrograms.glGetShaderInfoLog(bad, 4096).isEmpty());
        assertEquals(GLSMPrograms.glGetShaderInfoLog(bad, 4096).length() + 1, GLSMPrograms.glGetShaderi(bad, GL20.GL_INFO_LOG_LENGTH));
        GLSMPrograms.glDeleteShader(bad);
        final int program = unlinked();
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_INFO_LOG_LENGTH), "before the link");
        failRelink(program);
        assertFalse(GLSMPrograms.glGetProgramInfoLog(program, 4096).isEmpty());
        assertEquals(GLSMPrograms.glGetProgramInfoLog(program, 4096).length() + 1, GLSMPrograms.glGetProgrami(program, GL20.GL_INFO_LOG_LENGTH));
    }

    @Test
    void aProgramLinkedFromItsCompiledSourceOutlivesItsShaders() {
        final int vertex = GlTestSupport.compile(VERTEX, versioned(COVER_VS));
        final int fragment = GlTestSupport.compile(FRAGMENT, versioned(shows("", "vec4(1, 2, 3, 4)")));
        GLSMPrograms.glShaderSource(fragment, TRIVIAL_FS);
        final int program = programs.own(GlTestSupport.linkKeeping(vertex, fragment));
        final int empty = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glDeleteObjectARB(empty);
        assertFalse(GLSMPrograms.glIsProgram(empty));
        assertTrue(GLSMPrograms.glIsShader(vertex), "another object was deleted");
        for (int shader : new int[] {vertex, fragment}) {
            GLSMPrograms.glDetachShader(program, shader);
            GLSMPrograms.glDeleteShader(shader);
            assertFalse(GLSMPrograms.glIsShader(shader));
        }
        assertArrayEquals(new float[] {1, 2, 3, 4}, drawn(program));
    }

    @Test
    void aProgramInUseIsDeletedWhenAnotherOneIsUsed() {
        final int fragment = GlTestSupport.compile(FRAGMENT, TRIVIAL_FS);
        final int vertex = GlTestSupport.compile(VERTEX, versioned(COVER_VS));
        final int program = GlTestSupport.linkKeeping(vertex, fragment);
        GLSMPrograms.glDeleteShader(vertex);
        final int other = programs.link(COVER_VS, shows("", "vec4(2)"));
        GLSMPrograms.glUseProgram(program);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_DELETE_STATUS));
        GLSMPrograms.glDeleteShader(fragment);
        GLSMPrograms.glDeleteProgram(program);
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_DELETE_STATUS));
        assertArrayEquals(new float[] {1, 1, 1, 1}, drawn(program));
        GLSMPrograms.glUseProgram(other);
        assertFalse(GLSMPrograms.glIsProgram(program));
        assertFalse(GLSMPrograms.glIsShader(fragment), "deleted with its program");
    }

    @Test
    void validationFailsForTwoSamplerTypesOnOneUnit() {
        final int program = programs.link(COVER_VS, RICH_FS);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glValidateProgram(program);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_VALIDATE_STATUS), "all on unit 0");
        assertFalse(GLSMPrograms.glGetProgramInfoLog(program, 4096).isEmpty());
        GLSMPrograms.glUniform1i(location(program, "sky"), 1);
        GLSMPrograms.glUniform1(location(program, "shadows"), intBuffer(2, 2));
        GLSMPrograms.glValidateProgram(program);
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_VALIDATE_STATUS), "each on its own unit");
    }

    private int uniformBuffer(int... words) {
        final int buffer = buf.gen();
        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, Buf.words(words), GL15.GL_STATIC_DRAW);
        return buffer;
    }

    @Test
    void blocksFollowTheirBindingsAndRanges() {
        final int step = Math.max(256, GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT));
        final int last = GLSMQueries.glGetInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS) - 1;
        final int program = programs.link(COVER_VS, shows("layout(std140) uniform A { vec4 a; };\nlayout(std140) uniform B { vec4 b; };\nuniform float scale;", "(a + b) * scale"));
        final int buffer = uniformBuffer(Tex.texels(step, 1, (x, y) -> Float.floatToRawIntBits(x * 4f / step * 100 + x % 4)));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "A"), 3);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "B"), last);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(location(program, "scale"), 1f);
        for (int first = 0; first < 4; first += 2) {
            GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 3, buffer, (long) first * step, 16L);
            GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, last, buffer, (first + 1L) * step, 16L);
            assertArrayEquals(drawnBlock(step, first), drawn(program), 1e-3f, "from " + first);
        }
        assertEquals(buffer, GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING, 3));
    }

    private static float[] drawnBlock(int step, int first) {
        final float[] out = new float[4];
        for (int c = 0; c < 4; c++) {
            for (int slot = first; slot < first + 2; slot++) {
                final int x = slot * step / 4 + c;
                out[c] += x * 4f / step * 100 + x % 4;
            }
        }
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a block", "a block and a uniform", "a uniform and a block"})
    void aBlockSurvivesAClearBetweenDraws(String kind) {
        final String block = "layout(std140) uniform Tint { vec4 tint; };\n";
        final String uniform = "uniform float scale;\n";
        final boolean mixed = !kind.equals("a block");
        final String declared = mixed ? kind.startsWith("a block") ? block + uniform : uniform + block : block;
        final int program = programs.link(COVER_VS, shows(declared, mixed ? "tint * scale" : "tint"));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), 2);
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, uniformBuffer(Tex.texels(4, 1, (x, y) -> Float.floatToRawIntBits(x + 1))));
        GLSMPrograms.glUseProgram(program);
        if (mixed) GLSMPrograms.glUniform1f(location(program, "scale"), 2f);
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, 3, 1));
        GLSMRasterizer.glViewport(0, 0, 3, 1);
        Tex.scissor(0, 0, 1, 1);
        draw.cover(program);
        Tex.scissor(1, 0, 1, 1);
        Tex.clear(0.5f, 0.5f, 0.5f, 0.5f);
        Tex.scissor(2, 0, 1, 1);
        draw.cover(program);
        final float s = mixed ? 2f : 1f;
        assertArrayEquals(new float[] {s, 2 * s, 3 * s, 4 * s, 0.5f, 0.5f, 0.5f, 0.5f, s, 2 * s, 3 * s, 4 * s}, Tex.readFloats(0, 0, 3, 1));
    }

    @Test
    void aBlockInOneStageLeavesTheUniformsOfTheOther() {
        final int program = programs.link(
            "layout(std140) uniform Place { vec4 offset; };\nuniform float depth;\nflat out float z;\n" + COVER_VS.replace("{ ", "{ z = depth + offset.x; "),
            shows("flat in float z;\nuniform vec4 tint;", "tint + z"));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Place"), 2);
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, uniformBuffer(Tex.texels(4, 1, (x, y) -> Float.floatToRawIntBits(8f))));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(location(program, "depth"), 16f);
        GLSMPrograms.glUniform4f(location(program, "tint"), 1f, 2f, 3f, 4f);
        assertArrayEquals(new float[] {25, 26, 27, 28}, drawn(program));
    }

    @Test
    void aBlockAndAUniformChangeOneAtATime() {
        final int program = programs.link(COVER_VS, shows("layout(std140) uniform Tint { vec4 tint; };\nuniform float scale;", "tint * scale"));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), 2);
        final int[] tints = {uniformBuffer(Tex.texels(4, 1, (x, y) -> Float.floatToRawIntBits(x + 1))), uniformBuffer(Tex.texels(4, 1, (x, y) -> Float.floatToRawIntBits(x + 5)))};
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, 3, 1));
        GLSMRasterizer.glViewport(0, 0, 3, 1);
        GLSMPrograms.glUseProgram(program);
        for (int i = 0; i < 3; i++) {
            if (i != 1) GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, tints[i / 2]);
            if (i != 2) GLSMPrograms.glUniform1f(location(program, "scale"), i + 1);
            Tex.scissor(i, 0, 1, 1);
            draw.cover(program);
        }
        assertArrayEquals(new float[] {1, 2, 3, 4, 2, 4, 6, 8, 10, 12, 14, 16}, Tex.readFloats(0, 0, 3, 1));
    }

    @Test
    void aRelinkWithALargerBlockReadsAllOfIt() {
        final int program = programs.link(COVER_VS, shows("layout(std140) uniform Tint { vec4 tint; };", "tint"));
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, uniformBuffer(Tex.texels(8, 1, (x, y) -> Float.floatToRawIntBits(x + 1))));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), 2);
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, 2, 1));
        GLSMRasterizer.glViewport(0, 0, 2, 1);
        Tex.scissor(0, 0, 1, 1);
        draw.cover(program);
        relink(program, VERTEX, versioned(COVER_VS), FRAGMENT, versioned(shows("layout(std140) uniform Tint { vec4 first; vec4 tint; };", "tint")));
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), 2);
        Tex.scissor(1, 0, 1, 1);
        draw.cover(program);
        assertArrayEquals(new float[] {1, 2, 3, 4, 5, 6, 7, 8}, Tex.readFloats(0, 0, 2, 1));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"variables", "a block"})
    void explicitLocationsConnectWhateverTheNames(String kind) {
        require(Need.GLSL_460);
        final boolean block = kind.equals("a block");
        final String out = block ? "layout(location = 0) out Out { vec4 c; } made;\n" : "layout(location = 3) out vec4 c;\nlayout(location = 1) out vec4 two[2];\n";
        final String in = block ? "layout(location = 0) in In { vec4 c; } got;" : "layout(location = 1) in vec4 zwei[2];\nlayout(location = 3) in vec4 eins;";
        final String version = "#version 460 core\n";
        assertArrayEquals(new float[] {1, 2, 3, 4}, drawn(programs.link(
            version + out + COVER_VS.replace("{ ", block ? "{ made.c = vec4(1, 2, 3, 4); " : "{ c = vec4(0, 1, 2, 3); two[0] = vec4(0); two[1] = vec4(1); "),
            version + shows(in, block ? "got.c" : "eins + zwei[0] + zwei[1]"))));
    }
}
