package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.elements;
import static com.gtnewhorizons.angelica.glsm.suite.Buf.intBuffer;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.command;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class VertexInputSuite extends DrawRows {

    private static Row changed(String name, int cell, Consumer<DrawRows> change) {
        return row(name + " between two draws", cells(1, cell), t -> {
            t.doubles(1, 1, 1);
            GLSMDraws.glDrawArrays(T, 0, CELL);
            change.accept(t);
            GLSMDraws.glDrawArrays(T, 0, CELL);
        });
    }

    private static int source() {
        return GLSMQueries.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
    }

    static Stream<Row> doubles() {
        return Stream.of(
            changed("a write", 4, t -> GLSMBuffers.glBufferSubData(ARRAY, 0L, doubles(4))),
            changed("a copy", 4, t -> Buf.copy(t.buf.filled(doubles(4)), 0L, source(), 0L, Double.BYTES)),
            changed("a map", 4, t -> {
                GLSMBuffers.glMapBufferRange(ARRAY, 0L, Double.BYTES, GL30.GL_MAP_WRITE_BIT).order(ByteOrder.nativeOrder()).putDouble(0, 4);
                GLSMBuffers.glUnmapBuffer(ARRAY);
            }),
            changed("another buffer", 4, t -> t.doubles(1, 1, 4)),
            new Row("a persistent write between two draws", Need.BUFFER_STORAGE, cells(1, 4), t -> {
                final ByteBuffer mapped = t.persistentMap(ARRAY, doubles(1));
                pointer(1, 1, GL11.GL_DOUBLE, false, 0, 0L);
                GLSMDraws.glDrawArrays(T, 0, CELL);
                GLSMDraws.glFinish();
                mapped.putDouble(0, 4);
                GLSMDraws.glDrawArrays(T, 0, CELL);
            }),
            row("ranges of one array", cells(0, 1, 5, 6), t -> {
                t.doubles(0, 2, cellVertices());
                ranges();
            }),
            new Row("ranges of an array that stays mapped", Need.BUFFER_STORAGE, cells(0, 1, 5, 6), t -> {
                t.persistentMap(ARRAY, doubles(cellVertices()));
                pointer(0, 2, GL11.GL_DOUBLE, false, 0, 0L);
                ranges();
            }),
            row("two arrays", cells(2, 10), t -> {
                t.doubles(0, 2, cellVertices());
                t.doubles(1, 1, 0, 8);
                GLSMDraws.glDrawArraysInstanced(T, 2 * CELL, CELL, 2);
            }),
            // More than a backend keeps converted copies of.
            row("33 arrays and the first again", cells(1, 2, 9, 10), t -> {
                t.doubles(1, 1, 9);
                final int first = source();
                GLSMDraws.glDrawArrays(T, 0, CELL);
                for (int i = 0; i < 32; i++) {
                    t.doubles(1, 1, 1 + i % 2);
                    GLSMDraws.glDrawArrays(T, 0, CELL);
                }
                GLSMBuffers.glBindBuffer(ARRAY, first);
                pointer(1, 1, GL11.GL_DOUBLE, false, 0, 0L);
                GLSMDraws.glDrawArrays(T, CELL, CELL);
            }),
            row("a divisor of 2", cells(0, 3), t -> {
                t.doubles(1, 1, 0, 3, 5, 6);
                GLSMVertexInput.glVertexAttribDivisor(1, 2);
                GLSMDraws.glDrawArraysInstanced(T, 0, CELL, 4);
            }),
            row("quads", cells(2, 3, 6), t -> {
                t.doubles(0, 2, cellVertices());
                GLSMDraws.glDrawArrays(QUADS, CORNERS + 8, 8);
                GLSMDraws.glDrawArrays(QUADS, CORNERS + 24, 4);
            }),
            row("quads from a vertex inside a quad", cells(2, 3), t -> {
                t.doubles(0, 2, cellVertices());
                pointer(0, 2, GL11.GL_DOUBLE, false, 0, (CORNERS - 1) * 16L);
                GLSMDraws.glDrawArrays(QUADS, 9, 8);
            }),
            row("indices beyond their number", cells(6), t -> {
                t.doubles(0, 2, cellVertices());
                GLSMDraws.glDrawElements(T, CELL, UI, 6L * CELL * 4);
            }),
            row("multi arrays", cells(1, 4), t -> {
                t.doubles(0, 2, cellVertices());
                GLSMDraws.glMultiDrawArrays(T, intBuffer(4 * CELL, CELL), intBuffer(CELL, CELL));
            }),
            new Row("instances", Need.MULTI_DRAW_INDIRECT, cells(9), t -> {
                t.doubles(1, 1, 0, 8, 3);
                t.buf.bound(COMMANDS, command(CELL, 1, 0, CELL, 1));
                GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0);
            }));
    }

    private static void ranges() {
        for (int cell : new int[] {5, 6, 0}) GLSMDraws.glDrawArrays(T, cell * CELL, CELL);
        GLSMDraws.glDrawArrays(T, 0, 2 * CELL);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("doubles")
    void everyDrawReadsItsDoubles(Row row) {
        row.run(this);
        assertPainted(row.expected());
    }

    static Stream<Arguments> farArrays() {
        return Stream.of(Arguments.of("floats, 8 KiB behind the cells", GL11.GL_FLOAT, 8192, 8), Arguments.of("bytes, 8 KiB behind the cells", GL11.GL_BYTE, 8192, 1), Arguments.of("floats among the cells", GL11.GL_FLOAT, 8, 16));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("farArrays")
    void twoAttributesOfOneBufferStartApart(String name, int type, int offset, int stride) {
        cells();
        final ByteBuffer data = BufferUtils.createByteBuffer(16384);
        final double[] vertices = cellVertices();
        for (int i = 0; i < CORNERS * 2; i++) data.putFloat(i * 4, (float) vertices[i]);
        for (int i = offset + 3 * CELL * stride; i < data.capacity(); i += type == GL11.GL_BYTE ? 1 : 4) {
            if (type == GL11.GL_BYTE) data.put(i, (byte) -127);
            else data.putFloat(i, -1f);
        }
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(data));
        pointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
        pointer(1, 1, type, true, stride, offset);
        GLSMVertexInput.glVertexAttribDivisor(1, 0);
        GLSMDraws.glDrawArrays(T, 3 * CELL, CELL);
        assertPainted(cells(2));
    }

    @Test
    void aNameIsAVertexArrayFromItsFirstBindUntilItsDelete() {
        final int name = GLSMVertexInput.glGenVertexArrays();
        assertFalse(GLSMVertexInput.glIsVertexArray(name), "generated");
        GLSMVertexInput.glBindVertexArray(name);
        assertTrue(GLSMVertexInput.glIsVertexArray(name), "bound");
        GLSMVertexInput.glDeleteVertexArrays(name);
        assertFalse(GLSMVertexInput.glIsVertexArray(name), "deleted");
    }

    private static final int POINTS = 8;
    private static final String VALUE = "layout(location = 1) in vec4 a_value;\n";

    private int points(String inputs, String color) {
        target = draw.target(GL11.GL_RGBA8, POINTS, 1);
        Tex.clear(0);
        draw.array();
        return use(inputs + "flat out vec4 v_color;\nvoid main() { gl_Position = vec4((float(gl_InstanceID + gl_VertexID) + 0.5) / 4.0 - 1.0, 0.0, 0.0, 1.0); gl_PointSize = 1.0; v_color = " + color + "; }\n", FLAT_FS);
    }

    private void assertPoints(int... expected) {
        Tex.assertTexels(POINTS, (x, y) -> x < expected.length ? expected[x] : 0, target.read(), "points");
    }

    private static final int[] PALETTE = {rgba(0, 255, 0, 255), rgba(60, 195, 0, 255), rgba(120, 135, 0, 255), rgba(180, 75, 0, 255)};

    private void paletteArray(int divisor) {
        buf.bound(ARRAY, PALETTE);
        pointer(1, 4, UB, true, 4, 0L);
        GLSMVertexInput.glVertexAttribDivisor(1, divisor);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {1, 2, 3, Integer.MAX_VALUE})
    void aDivisorRepeatsAnElement(int divisor) {
        points(VALUE, "a_value");
        paletteArray(divisor);
        GLSMDraws.glDrawArraysInstanced(GL11.GL_POINTS, 0, 1, 4);
        assertPoints(IntStream.range(0, 4).map(i -> PALETTE[i / divisor]).toArray());
    }

    @Test
    void oneBufferIsReadPerVertexAndPerInstance() {
        points(VALUE + "layout(location = 2) in vec4 a_vertex;\n", "vec4(a_value.r, a_vertex.r, 0.0, 1.0)");
        paletteArray(1);
        pointer(2, 4, UB, true, 4, 0L);
        GLSMDraws.glDrawArraysInstanced(GL11.GL_POINTS, 2, 1, 3);
        assertPoints(0, 0, rgba(0, 120, 0, 255), rgba(60, 120, 0, 255), rgba(120, 120, 0, 255));
    }

    @Test
    void aDeletedBufferStaysWithTheVertexArrayThatHoldsIt() {
        points(VALUE, "a_value");
        paletteArray(1);
        final int array = GLSMQueries.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        final int colors = source();
        draw.array();
        GLSMBuffers.glDeleteBuffers(colors);
        GLSMVertexInput.glBindVertexArray(array);
        GLSMDraws.glDrawArraysInstanced(GL11.GL_POINTS, 0, 1, 4);
        assertPoints(PALETTE);
    }

    private record Format(String name, int size, int type, boolean normalized, String shaderType, Consumer<ByteBuffer> data, double... expected) {
        @Override public String toString() { return name; }
    }

    private static Format plain(String name, int size, int type, Consumer<ByteBuffer> data, double... expected) {
        return new Format(name, size, type, false, "vec4", data, expected);
    }

    private static Format normalized(String name, int size, int type, Consumer<ByteBuffer> data, double... expected) {
        return new Format(name, size, type, true, "vec4", data, expected);
    }

    static Stream<Format> formats() {
        final Consumer<ByteBuffer> packed = b -> b.putInt(0x80000000 | 0x1FF << 20 | 0x200 << 10 | 0x3FF);
        final Consumer<ByteBuffer> shorts = b -> b.putShort((short) -7).putShort((short) 300);
        return Stream.of(
            normalized("byte", 2, GL11.GL_BYTE, b -> b.put((byte) -128).put((byte) 127), -1, 1, 0, 1),
            normalized("unsigned byte", 2, UB, b -> b.put((byte) -1).put((byte) 51), 1, 0.2, 0, 1),
            plain("short", 2, GL11.GL_SHORT, shorts, -7, 300, 0, 1),
            plain("unsigned short", 1, US, b -> b.putShort((short) -1), 65535, 0, 0, 1),
            normalized("int", 1, GL11.GL_INT, b -> b.putInt(Integer.MIN_VALUE), -1, 0, 0, 1),
            plain("unsigned int", 1, UI, b -> b.putInt(-1), 4294967295.0, 0, 0, 1),
            plain("half", 1, GL30.GL_HALF_FLOAT, b -> b.putShort((short) 0x3E00), 1.5, 0, 0, 1),
            plain("float", 3, GL11.GL_FLOAT, b -> b.putFloat(6.25f).putFloat(-1).putFloat(3), 6.25, -1, 3, 1),
            plain("double", 1, GL11.GL_DOUBLE, b -> b.putDouble(-2.25), -2.25, 0, 0, 1),
            plain("fixed", 1, GL41.GL_FIXED, b -> b.putInt(-0x18000), -1.5, 0, 0, 1),
            normalized("bgra", GL12.GL_BGRA, UB, b -> b.put((byte) 0).put((byte) 51).put((byte) -1).put((byte) 102), 1, 0.2, 0, 0.4),
            plain("packed", 4, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, packed, 1023, 512, 511, 2),
            normalized("packed, signed", 4, GL33.GL_INT_2_10_10_10_REV, packed, -1 / 511.0, -1, 1, -1),
            normalized("packed bgra", GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, packed, 511 / 1023.0, 512 / 1023.0, 1, 2 / 3.0),
            plain("packed floats", 3, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV, b -> b.putInt(0x1E0 << 22 | 0x400 << 11 | 0x3C0), 1, 2, 1, 1),
            new Format("signed integers", 2, GL11.GL_SHORT, false, "ivec4", shorts, -7, 300, 0, 1),
            new Format("an unsigned integer", 1, UB, false, "uvec4", b -> b.put((byte) -1), 255, 0, 0, 1));
    }

    /** The second vertex lies where only a conversion reaches it on Vulkan and Metal. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("formats")
    void aVertexFormatReachesTheShader(Format f) {
        points(VALUE.replace("vec4", f.shaderType) + "uniform vec4 u_expected;\n", "vec4(lessThanEqual(abs(vec4(a_value) - u_expected), max(vec4(1.0), abs(u_expected)) * 1.0e-4))");
        GLSMPrograms.glUniform4f(Programs.location(GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "u_expected"),
            (float) f.expected[0], (float) f.expected[1], (float) f.expected[2], (float) f.expected[3]);
        final ByteBuffer data = BufferUtils.createByteBuffer(64);
        f.data.accept(data);
        data.position(18 + 19);
        f.data.accept(data);
        data.position(0);
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(data));
        for (int i = 0; i < 2; i++) {
            if (f.shaderType.equals("vec4")) GLSMVertexInput.glVertexAttribPointer(1, f.size, f.type, f.normalized, i * 19, i * 18L);
            else GLSMVertexInput.glVertexAttribIPointer(1, f.size, f.type, i * 19, i * 18L);
            GLSMVertexInput.glEnableVertexAttribArray(1);
            GLSMDraws.glDrawArrays(GL11.GL_POINTS, i, 1);
        }
        assertPoints(WHITE, WHITE);
    }

    static Stream<Arguments> placements() {
        return Stream.of(
            Arguments.of("one float", 1, GL11.GL_FLOAT, 0, 2), Arguments.of("one float", 1, GL11.GL_FLOAT, 6, 0),
            Arguments.of("two floats", 2, GL11.GL_FLOAT, 4, 0), Arguments.of("one byte", 1, UB, 24, 21),
            Arguments.of("one byte", 1, UB, 24, 22), Arguments.of("one byte", 1, UB, 24, 23));
    }

    @ParameterizedTest(name = "{0}, stride {3}, offset {4}")
    @MethodSource("placements")
    void anAttributeIsReadAtAnyOffsetAndStride(String name, int size, int type, int stride, int offset) {
        points(VALUE, "a_value");
        final int second = offset + (stride == 0 ? 4 : stride);
        final ByteBuffer data = BufferUtils.createByteBuffer(64);
        if (type == UB) data.put(second, (byte) 51);
        else data.putFloat(second, 0.2f);
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(data));
        pointer(1, size, type, true, stride, offset);
        GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, 2);
        assertPoints(rgba(0, size == 2 ? 51 : 0, 0, 255), rgba(51, 0, 0, 255));
    }

    @Test
    void formatsApartFromTheirBufferReadEachBindingInTurn() {
        require(Need.GL_43);
        cells();
        draw.array();
        use("layout(location = 0) in uvec2 a_pos;\nlayout(location = 1) in vec4 a_color;\nlayout(location = 2) in uint a_blue;\nflat out vec4 v_color;\n"
            + "void main() { gl_Position = vec4(vec2(a_pos) / 32767.5 - 1.0, 0.0, 1.0); v_color = vec4(a_color.rg, float(a_blue) / 255.0, 1.0); }\n", FLAT_FS);
        GLSMVertexInput.glVertexAttribIFormat(0, 2, US, 0);
        GLSMVertexInput.glVertexAttribFormat(1, 4, UB, true, 4);
        GLSMVertexInput.glVertexAttribIFormat(2, 1, UB, 8);
        for (int i = 0; i < 3; i++) {
            GLSMVertexInput.glVertexAttribBinding(i, 0);
            GLSMVertexInput.glEnableVertexAttribArray(i);
        }
        for (int right = 0; right < 2; right++) {
            final int left = right * 0x8000;
            final int color = right == 0 ? RED : GREEN;
            final int blue = right * 255;
            final int vertices = buf.filled(Buf.words(left, color, blue, left + 0x7FFF, color, blue, left + 0x7FFF | 0xFFFF0000, color, blue, left | 0xFFFF0000, color, blue));
            GLSMVertexInput.glBindVertexBuffer(0, vertices, 0L, 12);
            elements(T, right == 0 ? UI : US, 0, 1, 2, 2, 3, 0);
        }
        Tex.assertTexels(WIDTH, (x, y) -> x < WIDTH / 2 ? RED : rgba(0, 255, 255, 255), target.read(), "halves");
    }

    private record Constant(String name, String type, String color, Runnable first, int firstColor, Runnable second, int secondColor) {
        @Override public String toString() { return name; }
    }

    static Stream<Constant> constants() {
        return Stream.of(
            new Constant("floats", "vec4", "a_value", () -> GLSMCurrentAttribs.glVertexAttrib4f(2, 1, 0, 0, 1), RED, () -> GLSMCurrentAttribs.glVertexAttrib4f(2, 0, 1, 0, 1), GREEN),
            new Constant("integers", "ivec4", "vec4(equal(a_value, ivec4(-7, 100000, 3, -1)))", () -> GLSMCurrentAttribs.glVertexAttribI4i(2, -7, 100000, 3, -1), WHITE,
                () -> GLSMCurrentAttribs.glVertexAttribI4i(2, -7, 0, 3, 0), rgba(255, 0, 255, 0)),
            new Constant("unsigned integers", "uvec4", "vec4(equal(a_value, uvec4(4000000000u, 1u, 2u, 3u)))", () -> GLSMCurrentAttribs.glVertexAttribI4ui(2, (int) 4000000000L, 1, 2, 3), WHITE,
                () -> GLSMCurrentAttribs.glVertexAttribI4ui(2, 0, 1, 2, 3), rgba(0, 255, 255, 255)),
            new Constant("doubles", "vec4", "a_value", () -> GLSMCurrentAttribs.glVertexAttrib4d(2, 1, 0, 0, 1), RED, () -> GLSMCurrentAttribs.glVertexAttrib4d(2, 0, 0, 1, 1), BLUE),
            new Constant("an array that is switched off", "vec4", "a_value", () -> {
                GLSMCurrentAttribs.glVertexAttrib4f(2, 0, 0, 1, 1);
                GLSMVertexInput.glVertexAttribPointer(2, 4, UB, true, 0, 0L);
                GLSMVertexInput.glEnableVertexAttribArray(2);
            }, GREEN, () -> GLSMVertexInput.glDisableVertexAttribArray(2), BLUE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constants")
    void aConstantAttributeChangesBetweenDraws(Constant c) {
        cells();
        use(CELL_VS.replace("void main() {", "layout(location = 2) in " + c.type + " a_value;\nflat out vec4 v_color;\nvoid main() { v_color = " + c.color + ";"), FLAT_FS);
        final int[] green = new int[CELLS * CELL];
        Arrays.fill(green, GREEN);
        buf.bound(ARRAY, green);
        c.first.run();
        GLSMDraws.glDrawArraysInstanced(T, 0, CELL, 2);
        c.second.run();
        GLSMDraws.glDrawArraysInstanced(T, CELL, CELL, 2);
        Tex.assertTexels(WIDTH, (x, y) -> x % 8 == 0 ? c.firstColor : x % 8 == 1 ? c.secondColor : 0, target.read(), c.name);
    }

    @Test
    void eachProgramReadsTheConstantsOfItsOwnLocations() {
        final int both = points("layout(location = 1) in vec4 a;\nlayout(location = 3) in vec4 b;\n", "a + b");
        final int second = points("layout(location = 2) in vec4 a;\n", "a");
        GLSMCurrentAttribs.glVertexAttrib4f(1, 1, 0, 0, 0);
        GLSMCurrentAttribs.glVertexAttrib4f(2, 0, 1, 0, 1);
        GLSMCurrentAttribs.glVertexAttrib4f(3, 0, 0, 1, 1);
        for (int i = 0; i < 3; i++) {
            GLSMPrograms.glUseProgram(i == 1 ? both : second);
            GLSMDraws.glDrawArrays(GL11.GL_POINTS, i, 1);
        }
        assertPoints(GREEN, RED | BLUE, GREEN);
    }

    static Stream<Arguments> sixteenAttributes() {
        return Stream.of(
            Arguments.of("no arrays", 0, false, null, "", "true"), Arguments.of("1 array", 1, false, null, "", "true"),
            Arguments.of("8 arrays", 8, false, null, "", "true"), Arguments.of("15 arrays", 15, false, null, "", "true"),
            Arguments.of("16 arrays", 16, false, null, "", "true"), Arguments.of("8 interleaved arrays", 8, true, null, "", "true"),
            Arguments.of("12 interleaved arrays", 12, true, null, "", "true"), Arguments.of("16 interleaved arrays", 16, true, null, "", "true"),
            Arguments.of("no arrays, with a storage buffer", 0, false, Need.SSBO, "#version 430 core\nlayout(std430, binding = 0) readonly buffer Values { int values[]; };\n", "values.length() == 3 && values[2] == 9"),
            Arguments.of("no arrays, with gl_DrawID", 0, false, Need.GLSL_460, "#version 460 core\n", "gl_DrawID == 0"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sixteenAttributes")
    void sixteenAttributesFromArraysAndConstants(String name, int arrays, boolean interleaved, Need need, String declarations, String condition) {
        if (need != null) require(need);
        target = draw.target(GL11.GL_RGBA8, 1, 1);
        draw.array();
        final float[] values = new float[3 * 16 * 4];
        for (int i = 0; i < values.length; i++) values[i] = 1 + i / 4 % 16 + i % 4;
        for (int i = 0; i < 16; i++) {
            if (i >= arrays) {
                GLSMCurrentAttribs.glVertexAttrib4f(i, 1 + i, 2 + i, 3 + i, 4 + i);
                continue;
            }
            if (i == 0 || !interleaved) buf.bound(ARRAY, Buf.bits(values));
            pointer(i, 4, GL11.GL_FLOAT, false, 16 * 16, i * 16L);
        }
        final String inputs = IntStream.range(0, 16).mapToObj(i -> "layout(location = " + i + ") in vec4 a" + i + ";\n").collect(Collectors.joining());
        final String equal = IntStream.range(0, 16).mapToObj(i -> "a" + i + " == u_first + float(" + i + ")").collect(Collectors.joining(" && "));
        final int program = programs.link(declarations + inputs + "uniform vec4 u_first;\nflat out vec4 v_color;\nvoid main() { gl_Position = vec4(0.0, 0.0, 0.0, 1.0); gl_PointSize = 1.0;\n"
            + "v_color = " + equal + " && " + condition + " ? vec4(0.0, 1.0, 0.0, 1.0) : vec4(1.0, 0.0, 0.0, 1.0); }\n", FLAT_FS);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform4f(Programs.location(program, "u_first"), 1, 2, 3, 4);
        if (need == Need.SSBO) buf.boundAt(STORAGE, 0, 7, 8, 9);
        GLSMDraws.glDrawArrays(GL11.GL_POINTS, 2, 1);
        GLSMCurrentAttribs.glVertexAttrib4f(0, 0, 0, 0, 1);
        Tex.assertAll(GREEN, target.read(), "attributes");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {11, 12})
    void theLocationInTheShaderWinsOverTheBoundOne(int bound) {
        final int program = programs.own(GLSMPrograms.glCreateProgram());
        GLSMPrograms.glAttachShader(program, GlTestSupport.compile(GL20.GL_VERTEX_SHADER,
            "#version 330 core\nlayout(location = 11) in vec4 a;\nlayout(location = 12) in vec4 b;\nvoid main() { gl_Position = a + b; }\n"));
        GLSMPrograms.glAttachShader(program, GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, GlTestSupport.TRIVIAL_FS));
        GLSMPrograms.glBindAttribLocation(program, 10, "missing");
        GLSMPrograms.glBindAttribLocation(program, bound, "a");
        GLSMPrograms.glLinkProgram(program);
        assertEquals(List.of(11, 12), List.of(GLSMPrograms.glGetAttribLocation(program, "a"), GLSMPrograms.glGetAttribLocation(program, "b")));
    }
}
