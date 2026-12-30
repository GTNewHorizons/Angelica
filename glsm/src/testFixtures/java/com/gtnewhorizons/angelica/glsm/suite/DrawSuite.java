package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.intBuffer;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.WHITE_FS;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.command;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.commands;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class DrawSuite extends DrawRows {

    private static Row indirect(String name, int mode, int expected, int stride, int[]... commands) {
        return new Row(name, Need.MULTI_DRAW_INDIRECT, expected, t -> {
            t.buf.bound(COMMANDS, commands(stride, commands));
            GLSMDraws.glMultiDrawElementsIndirect(mode, UI, 0L, commands.length, stride);
        });
    }

    private static Row copied(String name, Need need, ToIntFunction<DrawRows> buffer, Runnable draw, int... words) {
        return new Row(name + " copied between two draws", need, cells(0, 2), t -> {
            final int written = buffer.applyAsInt(t);
            draw.run();
            Buf.copy(t.buf.filled(Buf.words(words)), 0L, written, 0L, words.length * 4L);
            draw.run();
        });
    }

    static Stream<Row> copies() {
        return Stream.of(
            copied("vertices", null, t -> t.cellBuffer, () -> GLSMDraws.glDrawArrays(T, 0, CELL), Buf.bits(2, -1, 3, -1, 3, 1, 2, -1, 3, 1, 2, 1)),
            copied("indices", null, t -> elementBuffer(), () -> GLSMDraws.glDrawElements(T, CELL, UI, 0L), 12, 13, 14, 15, 16, 17),
            copied("a command", Need.MULTI_DRAW_INDIRECT, t -> t.buf.bound(COMMANDS, command(CELL, 1, 0, 0, 0)), () -> GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0), command(CELL, 1, 2 * CELL, 0, 0)));
    }

    static Stream<Row> draws() {
        return Stream.of(
            row("another stride and another offset of the same buffer", cells(0, 1, 8, 10), () -> {
                GLSMDraws.glDrawArraysInstanced(T, 0, CELL, 2);
                pointer(1, 1, GL11.GL_FLOAT, false, 8, 0L);
                GLSMDraws.glDrawArraysInstanced(T, CELL, CELL, 2);
                pointer(1, 1, GL11.GL_FLOAT, false, 4, 4L);
                GLSMDraws.glDrawArraysInstanced(T, 2 * CELL, CELL, 1);
            }),
            row("arrays", cells(2), () -> GLSMDraws.glDrawArrays(T, 2 * CELL, CELL)),
            row("arrays, instanced", cells(1, 9), () -> GLSMDraws.glDrawArraysInstanced(T, CELL, CELL, 2)),
            row("multi arrays with a hole", cells(0, 5), () -> GLSMDraws.glMultiDrawArrays(T, intBuffer(0, 7, 5 * CELL), intBuffer(CELL, 0, CELL))),
            row("elements", cells(3), () -> GLSMDraws.glDrawElements(T, CELL, UI, 3L * CELL * 4)),
            row("elements, 16 bit", cells(3), t -> {
                t.everyVertex(US);
                GLSMDraws.glDrawElements(T, CELL, US, 3L * CELL * 2);
            }),
            row("elements, 8 bit", cells(3), t -> {
                t.everyVertex(UB);
                GLSMDraws.glDrawElements(T, CELL, UB, 3L * CELL);
            }),
            row("elements, one buffer read with two types", cells(0, 1), t -> {
                t.indices(US, CELL, CELL + 1, CELL + 2, CELL + 3, CELL + 4, CELL + 5, 0, 0, 0, 0, 1, 0, 2, 0, 3, 0, 4, 0, 5, 0);
                GLSMDraws.glDrawElements(T, CELL, US, 0L);
                GLSMDraws.glDrawElements(T, CELL, UI, 16L);
            }),
            row("elements from client memory", cells(3), () -> {
                GLSMBuffers.glBindBuffer(ELEMENTS, 0);
                GLSMDraws.glDrawElements(T, intBuffer(18, 19, 20, 21, 22, 23));
            }),
            row("elements, base vertex", cells(4), () -> GLSMDraws.glDrawElementsBaseVertex(T, CELL, UI, CELL * 4L, 3 * CELL)),
            row("elements, instanced", cells(0, 8), () -> GLSMDraws.glDrawElementsInstanced(T, CELL, UI, 0L, 2)),
            row("range elements", cells(6), () -> GLSMDraws.glDrawRangeElements(T, 6 * CELL, 7 * CELL - 1, CELL, UI, 6L * CELL * 4)),
            row("range elements, base vertex", cells(7), () -> GLSMDraws.glDrawRangeElementsBaseVertex(T, 6 * CELL, 7 * CELL - 1, CELL, UI, 6L * CELL * 4, CELL)),
            row("range of one vertex", NOTHING, () -> GLSMDraws.glDrawRangeElements(T, 6 * CELL, 6 * CELL, 1, UI, 6L * CELL * 4)),
            row("multi elements with a hole", cells(1, 4), () -> multiElements(T, UI, new int[] {CELL, 0, CELL}, new long[] {0L, 0L, 3L * CELL * 4}, new int[] {CELL, 0, CELL}, 3)),
            row("no vertices", NOTHING, () -> GLSMDraws.glDrawArrays(T, 0, 0)),
            row("no instances", NOTHING, () -> GLSMDraws.glDrawElementsInstanced(T, CELL, UI, 0L, 0)),
            row("rasterizer discard", NOTHING, () -> {
                GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
                GLSMDraws.glDrawArrays(T, 0, CELL);
                GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            }),
            row("restart in two index buffers", cells(1, 3, 4, 6), t -> {
                restart(100);
                for (int cell : new int[] {1, 4}) {
                    final int first = cell * CELL;
                    t.elements(STRIP, UI, first, first + 1, first + 5, first + 2, 100, first + 12, first + 13, first + 17, first + 14);
                }
            }),
            indirect("indirect", T, cells(0, 10), 0, command(CELL, 1, 0, 0, 0), command(CELL, 1, 2 * CELL, 0, 1)),
            indirect("indirect with gaps", T, cells(0, 3), 24, command(CELL, 1, 0, 0, 0), command(CELL, 1, 0, 3 * CELL, 0)),
            indirect("indirect commands that overlap", T, cells(0, 2), 16, command(CELL, 1, 0, 0, CELL), command(CELL, 1, 2 * CELL, 0, 0)),
            indirect("indirect without an instance", T, cells(1), 0, command(CELL, 0, 0, 0, 0), command(CELL, 1, CELL, 0, 0), command(CELL, 0, 0, 0, 0)),
            new Row("a direct draw after an indirect one", Need.MULTI_DRAW_INDIRECT, cells(3, 9), t -> {
                t.buf.bound(COMMANDS, command(CELL, 1, 0, CELL, 1));
                GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0);
                GLSMDraws.glDrawElements(T, CELL, UI, 3L * CELL * 4);
            }));
    }

    static Stream<Row> quads() {
        return Stream.of(
            row("arrays", cells(2, 3), () -> GLSMDraws.glDrawArrays(QUADS, CORNERS + 8, 8)),
            row("arrays, instanced", cells(1, 9), () -> GLSMDraws.glDrawArraysInstanced(QUADS, CORNERS + 4, 4, 2)),
            row("arrays, the restart index does not count", cells(0), () -> {
                restart(2);
                GLSMDraws.glDrawArrays(QUADS, CORNERS, 4);
            }),
            row("multi arrays", cells(0, 5), () -> GLSMDraws.glMultiDrawArrays(QUADS, intBuffer(CORNERS, CORNERS + 20), intBuffer(4, 4))),
            row("elements", cells(1), t -> t.elements(QUADS, UI, 6, 7, 8, 11)),
            row("elements from client memory, twice", cells(1, 2), () -> {
                GLSMBuffers.glBindBuffer(ELEMENTS, 0);
                GLSMDraws.glDrawElements(QUADS, intBuffer(6, 7, 8, 11));
                GLSMDraws.glDrawElements(QUADS, intBuffer(12, 13, 14, 17));
            }),
            row("elements, base vertex", cells(0, 1), t -> {
                t.indices(UI, 0, 1, 2, 3, 4, 5, 6, 7);
                GLSMDraws.glDrawElementsBaseVertex(QUADS, 8, UI, 0L, CORNERS);
            }),
            row("elements, instanced", cells(0, 8), t -> {
                t.indices(UI, CORNERS, CORNERS + 1, CORNERS + 2, CORNERS + 3);
                GLSMDraws.glDrawElementsInstanced(QUADS, 4, UI, 0L, 2);
            }),
            row("range elements", cells(1, 2), t -> {
                t.indices(UI, IntStream.range(CORNERS + 4, CORNERS + 12).toArray());
                GLSMDraws.glDrawRangeElements(QUADS, CORNERS + 4, CORNERS + 11, 8, UI, 0L);
            }),
            row("multi elements", cells(0, 3), t -> {
                t.indices(UI, 0, 1, 2, 3, 4, 5, 6, 7);
                multiElements(QUADS, UI, new int[] {4, 4}, new long[] {0L, 16L}, new int[] {CORNERS, CORNERS + 8}, 2);
            }),
            indirect("indirect", QUADS, cells(4, 9), 0, command(4, 1, 0, CORNERS + 16, 0), command(4, 1, 4, CORNERS, 1)),
            row("strip, base vertex", cells(0, 1), t -> {
                t.indices(UI, 0, 3, 1, 2, 5, 6);
                GLSMDraws.glDrawElementsBaseVertex(GL11.GL_QUAD_STRIP, 6, UI, 0L, CORNERS);
            }),
            row("polygon, base vertex", cells(2), t -> {
                t.indices(UI, 0, 1, 2, 3);
                GLSMDraws.glDrawElementsBaseVertex(GL11.GL_POLYGON, 4, UI, 0L, CORNERS + 8);
            }),
            row("fan, instanced", cells(3, 11), () -> GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_FAN, CORNERS + 12, 4, 2)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"draws", "copies", "quads"})
    void everyCallPaintsItsCells(Row row) {
        row.run(this);
        assertPainted(row.expected());
    }

    @ParameterizedTest(name = "{0} commands, stride {1}, offset {2}")
    @CsvSource({"1, 0, 16", "64, 0, 16", "64, 20, 4", "4, 32, 16", "64, 32, 16"})
    void eachIndirectCommandDrawsOnce(int count, int stride, int offset) {
        require(Need.MULTI_DRAW_INDIRECT);
        cells();
        use(CELL_VS, "out vec4 color;\nvoid main() { color = vec4(9.0 / 255.0); }\n");
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        final int step = (stride == 0 ? 20 : stride) / 4;
        final int[] words = new int[offset / 4 + count * step];
        final int[] times = new int[WIDTH];
        for (int i = 0; i < count; i++) {
            final int cell = (i * 13 + 5) % CELLS;
            final int instance = i / CELLS & 1;
            times[cell + instance * 8]++;
            System.arraycopy(command(CELL, 1, 0, cell * CELL, instance), 0, words, offset / 4 + i * step, 5);
        }
        buf.bound(COMMANDS, words);
        GLSMDraws.glMultiDrawElementsIndirect(T, UI, offset, count, stride);
        Tex.assertTexels(WIDTH, (x, y) -> times[x] * 0x09090909, target.read(), "commands");
    }

    private static Row shifted(String name, Need need, int expected, String cells, Consumer<DrawRows> gl) {
        return new Row(cells + ", " + name, need, expected, t -> {
            require(Need.GLSL_460);
            t.use("#version 460 core\nlayout(location = 0) in vec2 cell;\nvoid main() { gl_Position = vec4((cell.x + float(" + cells + ")) / 8.0 - 1.0, cell.y, 0.0, 1.0); }\n", WHITE_FS);
            gl.accept(t);
        });
    }

    static Stream<Row> builtins() {
        return Stream.of(
            shifted("base instance", Need.MULTI_DRAW_INDIRECT, cells(0, 1), "gl_InstanceID", t -> {
                t.buf.bound(COMMANDS, command(CELL, 2, 0, 0, 5));
                GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0);
            }),
            shifted("arrays with a hole", null, cells(0, 2), "gl_DrawID", t -> GLSMDraws.glMultiDrawArrays(T, intBuffer(0, 7, 0), intBuffer(CELL, 0, CELL))),
            shifted("elements with a hole", null, cells(0, 2), "gl_DrawID", t -> multiElements(T, UI, new int[] {CELL, 0, CELL}, new long[3], new int[3], 3)),
            shifted("commands", Need.MULTI_DRAW_INDIRECT, cells(0, 1), "gl_DrawID", t -> {
                t.buf.bound(COMMANDS, commands(0, command(CELL, 1, 0, 0, 0), command(CELL, 1, 0, 0, 0)));
                GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 2, 0);
            }),
            shifted("arrays", null, cells(1), "gl_BaseVertex", t -> GLSMDraws.glDrawArrays(T, CELL, CELL)),
            shifted("instanced arrays", null, cells(2), "gl_BaseVertex", t -> GLSMDraws.glDrawArraysInstanced(T, 2 * CELL, CELL, 2)),
            shifted("multi arrays", null, cells(1, 3), "gl_BaseVertex", t -> GLSMDraws.glMultiDrawArrays(T, intBuffer(CELL, 3 * CELL), intBuffer(CELL, CELL))),
            shifted("elements", null, cells(7), "gl_BaseVertex", t -> GLSMDraws.glDrawElementsBaseVertex(T, CELL, UI, 0L, CELL)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("builtins")
    void aShaderReadsWhatGlSaysOfItsDraw(Row row) {
        row.run(this);
        assertPainted(row.expected());
    }

    private static Stream<Arguments> provoking(Row draw, int lower, int upper, int firstLower, int firstUpper) {
        return Stream.of(
            Arguments.of(draw, "the last vertex", GL32.GL_LAST_VERTEX_CONVENTION, lower, upper),
            Arguments.of(draw, "the first vertex", GL32.GL_FIRST_VERTEX_CONVENTION, firstLower, firstUpper));
    }

    static Stream<Arguments> provoking() {
        final Row strip = row("strip", 0, t -> t.elements(STRIP, US, 6, 7, 11, 8));
        final Row lines = row("lines", 0, t -> {
            t.attribute(0, 2, 1.5f, -2, 1.5f, 0, 1.5f, 0, 1.5f, 2);
            GLSMDraws.glDrawArrays(GL11.GL_LINES, 0, 4);
        });
        final Row quads = row("indexed quads", 0, t -> t.elements(QUADS, UI, 6, 7, 8, 11));
        final Stream<Row> cells = Stream.of(
            row("arrays", 0, () -> GLSMDraws.glDrawArrays(T, CELL, CELL)),
            row("multi arrays", 0, () -> GLSMDraws.glMultiDrawArrays(T, intBuffer(CELL), intBuffer(CELL))),
            row("elements", 0, () -> GLSMDraws.glDrawElements(T, CELL, UI, CELL * 4L)),
            row("elements, base vertex", 0, () -> GLSMDraws.glDrawElementsBaseVertex(T, CELL, UI, 0L, CELL)),
            row("elements, 16 bit", 0, t -> t.elements(T, US, 6, 7, 8, 9, 10, 11)),
            row("elements, 8 bit", 0, t -> t.elements(T, UB, 6, 7, 8, 9, 10, 11)),
            row("elements from the second index on", 0, t -> {
                t.indices(US, 0, 6, 7, 8, 9, 10, 11);
                GLSMDraws.glDrawElements(T, CELL, US, 2L);
            }),
            row("elements from the third index on", 0, t -> {
                t.indices(US, 0, 0, 6, 7, 8, 9, 10, 11);
                GLSMDraws.glDrawElements(T, CELL, US, 4L);
            }),
            row("elements with a cut", 0, t -> {
                restart(100);
                t.elements(T, US, 6, 7, 8, 100, 9, 10, 11);
            }),
            new Row("elements that are a storage buffer too", Need.SSBO, 0, t -> {
                GLSMBuffers.glBindBufferBase(STORAGE, 0, GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
                GLSMDraws.glDrawElements(T, CELL, UI, CELL * 4L);
            }),
            row("multi elements", 0, () -> multiElements(T, UI, new int[] {CELL, CELL}, new long[2], new int[] {3 * CELL, CELL}, 2)),
            indirect("indirect", T, 0, 0, command(CELL, 1, CELL, 0, 0)),
            indirect("indirect commands of one triangle", T, 0, 0, command(3, 1, 6, 0, 0), command(3, 1, 9, 0, 0)));
        return Stream.of(cells.flatMap(draw -> provoking(draw, 8, 11, 6, 9)), provoking(strip, 11, 8, 6, 7), provoking(lines, 1, 3, 0, 2),
            Stream.of(Arguments.of(quads, "the last vertex", GL32.GL_LAST_VERTEX_CONVENTION, 11, 11))).flatMap(rows -> rows);
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("provoking")
    void aFlatColorComesFromTheProvokingVertex(Row row, String name, int convention, int lower, int upper) {
        final Consumer<DrawRows> gl = row.gl();
        new Row(row.name(), row.need(), 0, t -> {
            t.use(VERTEX_ID_VS, FLAT_FS);
            GLSMDraws.glProvokingVertex(convention);
            gl.accept(t);
        }).run(this);
        assertProvoking(target.read(), 1, lower, upper);
    }

    private static void assertProvoking(int[] texels, int cell, int lower, int upper) {
        assertEquals(List.of(lower, upper), List.of(texels[cell] & 0xFF, texels[(HEIGHT - 1) * WIDTH + cell] & 0xFF), "vertices of cell " + cell);
    }

    @Test
    void theProvokingVertexChangesBetweenTwoDraws() {
        cells();
        use(VERTEX_ID_VS, FLAT_FS);
        GLSMDraws.glDrawArrays(T, CELL, CELL);
        GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION);
        GLSMDraws.glDrawArrays(T, 2 * CELL, CELL);
        final int[] texels = target.read();
        assertProvoking(texels, 1, 8, 11);
        assertProvoking(texels, 2, 12, 15);
    }

    private static final int VALUE = GL11.GL_INVALID_VALUE;
    private static final int ENUM = GL11.GL_INVALID_ENUM;
    private static final int OPERATION = GL11.GL_INVALID_OPERATION;

    private static void map(int target) {
        GLSMBuffers.glMapBufferRange(target, 0L, 4L, GL30.GL_MAP_WRITE_BIT);
    }

    private static Row incomplete(String name, int count) {
        return row(name, GL30.GL_INVALID_FRAMEBUFFER_OPERATION, t -> {
            t.tex.fbo(GL30.GL_FRAMEBUFFER);
            GLSMDraws.glDrawArrays(T, 0, count);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, t.target.fbo());
        });
    }

    private static Row indirectError(String name, int error, Runnable setup, int type, long offset, int draws, int stride) {
        return new Row("indirect, " + name, Need.MULTI_DRAW_INDIRECT, error, t -> {
            t.buf.bound(COMMANDS, command(CELL, 1, 0, 0, 0));
            setup.run();
            GLSMDraws.glMultiDrawElementsIndirect(T, type, offset, draws, stride);
        });
    }

    private static Row secondColor(String name, int... factors) {
        return row(name + " with two draw buffers", OPERATION, t -> {
            Tex.attachAll(t.target.color(), t.tex.target(GL11.GL_RGBA8, WIDTH, HEIGHT));
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMBlend.tryBlendFuncSeparate(factors[0], factors[1], factors[2], factors[3]);
            GLSMDraws.glDrawArrays(T, 0, CELL);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMFramebuffer.glDrawBuffer(C0);
        });
    }

    static Stream<Row> errors() {
        final Runnable asIs = () -> {};
        return Stream.of(
            row("negative count", VALUE, () -> GLSMDraws.glDrawArrays(T, 0, -1)),
            row("negative first vertex", VALUE, () -> GLSMDraws.glDrawArrays(T, -1, CELL)),
            row("negative instance count", VALUE, () -> GLSMDraws.glDrawArraysInstanced(T, 0, CELL, -1)),
            row("negative count among many", VALUE, () -> GLSMDraws.glMultiDrawArrays(T, intBuffer(0, 0), intBuffer(CELL, -1))),
            row("negative index count among many", VALUE, () -> multiElements(T, UI, new int[] {CELL, -1}, new long[2], new int[2], 2)),
            row("negative number of draws", VALUE, () -> multiElements(T, UI, new int[1], new long[1], new int[1], -1)),
            row("range that ends before it starts", VALUE, () -> GLSMDraws.glDrawRangeElements(T, 5, 4, CELL, UI, 0L)),
            row("range that ends before it starts, base vertex", VALUE, () -> GLSMDraws.glDrawRangeElementsBaseVertex(T, 5, 4, CELL, UI, 0L, 0)),
            row("bad mode", ENUM, () -> GLSMDraws.glDrawArrays(GL40.GL_PATCHES + 1, 0, CELL)),
            row("bad index type", ENUM, () -> GLSMDraws.glDrawElements(T, CELL, GL11.GL_FLOAT, 0L)),
            incomplete("incomplete framebuffer", CELL),
            incomplete("incomplete framebuffer without vertices", 0),
            new Row("patches without tessellation", Need.TESSELLATION, OPERATION, t -> GLSMDraws.glDrawArrays(GL40.GL_PATCHES, 0, 3)),
            new Row("triangles with tessellation", Need.TESSELLATION, OPERATION, t -> {
                final int cells = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
                GLSMPrograms.glUseProgram(t.programs.link(Draw.POSITION_VS, null, "layout(triangles) in;\nvoid main() { gl_Position = gl_in[0].gl_Position; }\n", null, WHITE_FS));
                GLSMDraws.glDrawArrays(T, 0, CELL);
                GLSMPrograms.glUseProgram(cells);
            }),
            row("samplers of two kinds on one unit", OPERATION, t -> {
                final int program = t.use(CELL_VS, "uniform sampler2D a;\nuniform sampler3D b;\nout vec4 color;\nvoid main() { color = vec4(1.0) + texture(a, vec2(0.0)) + texture(b, vec3(0.0)); }\n");
                GLSMDraws.glDrawArrays(T, 0, CELL);
                GLSMPrograms.glUniform1i(Programs.location(program, "b"), 1);
            }),
            secondColor("GL_SRC1_COLOR", GL33.GL_SRC1_COLOR, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO),
            secondColor("GL_ONE_MINUS_SRC1_COLOR", GL11.GL_ONE, GL33.GL_ONE_MINUS_SRC1_COLOR, GL11.GL_ONE, GL11.GL_ZERO),
            secondColor("GL_SRC1_ALPHA", GL11.GL_ONE, GL11.GL_ZERO, GL15.GL_SRC1_ALPHA, GL11.GL_ZERO),
            secondColor("GL_ONE_MINUS_SRC1_ALPHA", GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL33.GL_ONE_MINUS_SRC1_ALPHA),
            indirectError("negative number of draws", VALUE, asIs, UI, 0L, -1, 0),
            indirectError("stride of 6", VALUE, asIs, UI, 0L, 1, 6),
            indirectError("bad index type", ENUM, asIs, GL11.GL_FLOAT, 0L, 1, 0),
            indirectError("offset of 2", VALUE, asIs, UI, 2L, 1, 0),
            indirectError("mapped", OPERATION, () -> map(COMMANDS), UI, 0L, 1, 0),
            indirectError("past the end", OPERATION, asIs, UI, 4L, 1, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorDrawsNothing(Row row) {
        row.run(this);
        GlState.assertError(row.expected(), () -> {}, row.name());
        GLSMDraws.glDrawArrays(T, CELL, CELL);
        assertPainted(cells(1));
    }

    static Stream<Arguments> inputs() {
        return Stream.of(
            Arguments.of("points", List.of(GL11.GL_POINTS)),
            Arguments.of("lines", List.of(GL11.GL_LINES, GL11.GL_LINE_LOOP, GL11.GL_LINE_STRIP)),
            Arguments.of("lines_adjacency", List.of(GL32.GL_LINES_ADJACENCY, GL32.GL_LINE_STRIP_ADJACENCY)),
            Arguments.of("triangles", List.of(T, STRIP, GL11.GL_TRIANGLE_FAN)),
            Arguments.of("triangles_adjacency", List.of(GL32.GL_TRIANGLES_ADJACENCY, GL32.GL_TRIANGLE_STRIP_ADJACENCY)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputs")
    void aGeometryShaderTakesTheModesOfItsInput(String input, List<Integer> allowed) {
        require(Need.GEOMETRY);
        cells();
        GLSMPrograms.glUseProgram(programs.link(CELL_VS, "layout(" + input + ") in;\nlayout(points, max_vertices = 1) out;\nvoid main() { gl_Position = gl_in[0].gl_Position; gl_PointSize = 1.0; EmitVertex(); }\n", WHITE_FS));
        final int[] modes = {GL11.GL_POINTS, GL11.GL_LINES, GL11.GL_LINE_LOOP, GL11.GL_LINE_STRIP, T, STRIP, GL11.GL_TRIANGLE_FAN,
            GL32.GL_LINES_ADJACENCY, GL32.GL_LINE_STRIP_ADJACENCY, GL32.GL_TRIANGLES_ADJACENCY, GL32.GL_TRIANGLE_STRIP_ADJACENCY};
        for (int mode : modes) {
            GlState.assertError(allowed.contains(mode) ? GL11.GL_NO_ERROR : OPERATION, () -> GLSMDraws.glDrawArrays(mode, 0, CELL), input + ", mode " + mode);
        }
    }

    private static Scene mode(String name, int mode, int[] vertices, int[] lit, int[] dark) {
        return new Scene(name, null, vertices, t -> GLSMDraws.glDrawArrays(mode, 0, vertices.length / 2), lit, dark);
    }

    static Stream<Scene> modes() {
        final int[] loop = centers(8, 8, 23, 8, 23, 23, 8, 23);
        final int[] square = corners(2, 2, 14, 2, 14, 14, 2, 14);
        final int[] twoQuads = corners(2, 2, 14, 2, 14, 14, 2, 14, 18, 18, 30, 18, 30, 30, 18, 30);
        final int[] quadsLit = pixels(12, 12, 12, 4, 28, 28, 20, 28);
        final int[] quadsDark = pixels(16, 16, 4, 20);
        return Stream.of(
            mode("points", GL11.GL_POINTS, centers(4, 4, 20, 8), pixels(4, 4, 20, 8), pixels(5, 4, 12, 6)),
            mode("lines", GL11.GL_LINES, centers(4, 4, 20, 4, 4, 8, 20, 8), pixels(10, 4, 10, 8), pixels(10, 6)),
            mode("line strip", GL11.GL_LINE_STRIP, loop, pixels(16, 8, 23, 16, 16, 23), pixels(8, 16, 16, 16)),
            mode("line loop", GL11.GL_LINE_LOOP, loop, pixels(16, 8, 23, 16, 16, 23, 8, 16), pixels(16, 16)),
            new Scene("line loop from client indices", null, loop, t -> GLSMDraws.glDrawElements(GL11.GL_LINE_LOOP, Buf.elements(US, 0, 1, 2, 3).asShortBuffer()), pixels(16, 8, 8, 16), pixels(16, 16)),
            mode("triangles", T, corners(2, 2, 14, 2, 2, 14, 18, 18, 30, 18, 18, 30), pixels(4, 4, 20, 20), pixels(12, 12, 16, 16, 4, 20)),
            mode("triangle strip", STRIP, corners(2, 2, 14, 2, 2, 14, 14, 14), pixels(4, 4, 12, 12), pixels(20, 20, 16, 4)),
            mode("triangle fan", GL11.GL_TRIANGLE_FAN, square, pixels(4, 12, 4, 8, 12, 4), pixels(20, 20, 16, 4)),
            new Scene("triangle fan of elements", null, square, t -> t.elements(GL11.GL_TRIANGLE_FAN, US, 0, 1, 2, 3), pixels(4, 12, 4, 8, 12, 4), pixels(20, 20)),
            mode("quads", QUADS, twoQuads, quadsLit, quadsDark),
            mode("quad strip with an odd last vertex", GL11.GL_QUAD_STRIP, corners(2, 2, 2, 14, 14, 2, 14, 14, 26, 2, 26, 14, 30, 2), pixels(4, 12, 12, 4, 24, 12, 16, 4), pixels(28, 4, 4, 20)),
            mode("polygon", GL11.GL_POLYGON, corners(2, 2, 14, 2, 14, 14, 8, 20, 2, 14), pixels(4, 4, 12, 12, 8, 16), pixels(12, 18, 20, 20)),
            new Scene("line strip with adjacency", Need.GEOMETRY, centers(4, 20, 4, 4, 20, 4, 20, 20, 4, 28), t -> GLSMDraws.glDrawArrays(GL32.GL_LINE_STRIP_ADJACENCY, 0, 5), pixels(10, 4, 20, 10), pixels(4, 12, 12, 24)),
            new Scene("triangles with adjacency", Need.GEOMETRY, corners(2, 2, 30, 30, 14, 2, 30, 30, 2, 14, 30, 30), t -> GLSMDraws.glDrawArrays(GL32.GL_TRIANGLES_ADJACENCY, 0, 6), pixels(4, 4), pixels(12, 12, 20, 20)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modes")
    void everyModeCoversItsPixels(Scene scene) {
        drawScene(scene);
    }

    private static final String POINT = "gl_PointSize = 7.0;";
    private static final String EIGHT = "{ if (u_enabled) { " + distances(i -> "dot(u_planes[" + i + "], gl_Position)") + " } else { " + distances(i -> i == 1 ? "-2.0" : "-1.0") + " } }";

    private static String distances(IntFunction<String> value) {
        return IntStream.range(0, 8).mapToObj(i -> "gl_ClipDistance[" + i + "] = " + value.apply(i) + ";").collect(Collectors.joining(" "));
    }

    private static String vertex(String declarations, String writes) {
        return declarations + "\nout float v_filler;\nuniform bool u_enabled;\nuniform vec4 u_planes[8];\n" + Draw.COVER_VS.replace("; }", "; v_filler = 1.0;\n" + writes + "\n}");
    }

    private static String controlled(String declarations, String writes, String scale) {
        return "layout(vertices = 3) out;\n" + declarations + "\nin float v_filler[];\nout float c_filler[];\nvoid main() {\n" + writes + """
                gl_out[gl_InvocationID].gl_Position = vec4(gl_in[gl_InvocationID].gl_Position.xyz * (%s), 1.0);
                c_filler[gl_InvocationID] = v_filler[gl_InvocationID];
                gl_TessLevelOuter = float[4](1.0, 1.0, 1.0, 1.0);
                gl_TessLevelInner = float[2](1.0, 1.0);
            }
            """.formatted(scale);
    }

    private static String evaluated(String filler, String writes, String scale) {
        return "layout(triangles) in;\nin float " + filler + "[];\nvoid main() {\n" + """
                vec4 p = gl_TessCoord.x * gl_in[0].gl_Position + gl_TessCoord.y * gl_in[1].gl_Position + gl_TessCoord.z * gl_in[2].gl_Position;
                gl_Position = vec4(p.xyz * %s[0] * (%s), 1.0);
            """.formatted(filler, scale) + writes + "\n}\n";
    }

    private static String emitted(String filler) {
        return "layout(triangles) in;\nlayout(triangle_strip, max_vertices = 3) out;\nin float " + filler + "[];\nvoid main() {\n"
            + "for (int i = 0; i < 3; i++) { gl_Position = vec4(gl_in[i].gl_Position.xyz * " + filler + "[i], 1.0); EmitVertex(); }\n}\n";
    }

    private static Arguments stages(String name, String vertex, String control, String evaluation, String geometry) {
        return Arguments.of(name, vertex, control, evaluation, geometry);
    }

    static Stream<Arguments> stages() {
        final String outputs = "gl_out[gl_InvocationID].gl_PointSize = 7.0; gl_out[gl_InvocationID].gl_ClipDistance[0] = -1.0; gl_out[gl_InvocationID].gl_ClipDistance[1] = -2.0;\n";
        final String eight = vertex("", EIGHT);
        final String control = controlled("", "", "1.0");
        final String own = evaluated("c_filler", "", "1.0");
        final String generated = evaluated("v_filler", "", "1.0");
        final String two = "gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; }";
        final String readsTwo = own.replace("in float", "in " + two + " gl_in[gl_MaxPatchVertices];\nin float");
        final String declaresTwo = "out " + two + " gl_out[];";
        final String written = evaluated("c_filler", distances(i -> "-1.0") + POINT + " e_filler = 1.0;", "1.0").replace("in float", "out float e_filler;\nin float");
        return Stream.of(
            stages("a size, no control", vertex("", POINT), null, generated, null),
            stages("a size, control", vertex("", POINT), control, own, null),
            stages("a size, control reads it", vertex("", POINT), controlled("", "", "min(gl_in[0].gl_PointSize, 1.0)"), own, null),
            stages("a distance, control", vertex("", "gl_ClipDistance[0] = -1.0;"), control, own, null),
            stages("eight, no control", eight, null, generated, null),
            stages("control reads its neighbor", eight, controlled(declaresTwo, outputs + "barrier();\n", "gl_out[(gl_InvocationID + 1) % 3].gl_ClipDistance[1] * -0.5"), readsTwo, null),
            stages("control outputs, unread", vertex("", ""), controlled(declaresTwo, outputs, "1.0"), readsTwo, null),
            stages("the vertex block redeclared", vertex("out gl_PerVertex { vec4 gl_Position; };", ""), controlled("in gl_PerVertex { vec4 gl_Position; } gl_in[gl_MaxPatchVertices];", "", "1.0"), own, null),
            stages("geometry", vertex("", EIGHT + POINT), null, null, emitted("v_filler")),
            stages("geometry after evaluation", eight, control, written, emitted("e_filler")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stages")
    void onlyTheBuiltinsOfTheLastStageCount(String name, String vertex, String control, String evaluation, String geometry) {
        require(Need.CLIP_DISTANCES);
        if (evaluation != null) require(Need.TESSELLATION);
        if (geometry != null) require(Need.GEOMETRY);
        target = draw.target();
        draw.array();
        GLSMEnable.glEnable(GL30.GL_CLIP_DISTANCE0);
        GLSMPrograms.glUseProgram(programs.link(vertex, control, evaluation, geometry, WHITE_FS));
        GLSMDraws.glDrawArrays(evaluation != null ? GL40.GL_PATCHES : T, 0, 3);
        Tex.assertAll(WHITE, target.read(), name);
    }

    static Stream<Arguments> eightDistances() {
        return Stream.of(
            Arguments.of("by index", vertex("", distances(i -> "1.0"))),
            Arguments.of("in a loop", vertex("out float gl_ClipDistance[8];", "for (int i = 0; i < 8; i++) gl_ClipDistance[i] = 1.0;")),
            Arguments.of("whole", vertex("const int N = 8;\nout float gl_ClipDistance[N];", "gl_ClipDistance = float[N](1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0);")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("eightDistances")
    void aVertexShaderMayWriteAllEightDistances(String name, String vertex) {
        require(Need.CLIP_DISTANCES);
        target = draw.target();
        GLSMEnable.glEnable(GL30.GL_CLIP_DISTANCE0);
        draw.cover(programs.link(vertex, WHITE_FS));
        Tex.assertAll(WHITE, target.read(), name);
    }

    @Test
    void aUniformAndASamplerOfTheGeometryStageReachThePixels() {
        require(Need.GEOMETRY);
        target = draw.target();
        final int program = programs.link(Draw.COVER_VS, """
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            uniform vec4 u_tint;
            uniform sampler2D u_tex;
            out vec4 g_color;
            void main() {
                for (int i = 0; i < 3; i++) {
                    g_color = u_tint * textureLod(u_tex, gl_in[i].gl_Position.xy * 0.5 + 0.5, 0.0);
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
            }
            """, "in vec4 g_color;\nout vec4 color;\nvoid main() { color = g_color; }\n");
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform4f(Programs.location(program, "u_tint"), 0.5f, 1, 1, 1);
        tex.filled(GL11.GL_RGBA8, 1, 1, rgba(255, 128, 0, 255));
        draw.cover(program);
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(128, 128, 0, 255), target.read(), 1, "tint times texel");
    }

    static Stream<Arguments> layered() {
        return Stream.of(Arguments.of("array", GL30.GL_TEXTURE_2D_ARRAY, 3), Arguments.of("cube map", GL13.GL_TEXTURE_CUBE_MAP, 6), Arguments.of("3D", GL12.GL_TEXTURE_3D, 4));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("layered")
    void theVertexShaderChoosesTheLayer(String name, int kind, int layers) {
        require(Need.VERTEX_LAYER);
        final int texture = tex.texture(kind);
        final boolean cube = kind == GL13.GL_TEXTURE_CUBE_MAP;
        if (cube) for (int face = 0; face < 6; face++) Tex.image(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL11.GL_RGBA8, 4, 4, GL11.GL_RGBA, UB);
        else Tex.image3D(kind, GL11.GL_RGBA8, 4, 4, layers, GL11.GL_RGBA, UB);
        Tex.maxLevel(kind, 0);
        tex.fbo(GL30.GL_FRAMEBUFFER);
        Tex.attachWhole(C0, texture);
        GLSMRasterizer.glViewport(0, 0, 4, 4);
        Tex.clear(0);
        draw.array();
        use("#version 430 core\n#extension GL_ARB_shader_viewport_layer_array : require\nflat out vec4 v_color;\n" + Draw.COVER_VS.replace("{", "{ gl_Layer = gl_InstanceID; v_color = vec4(float(gl_InstanceID + 1) * 40.0 / 255.0, 1.0, 0.0, 1.0);"), FLAT_FS);
        GLSMDraws.glDrawArraysInstanced(T, 0, 3, layers);
        for (int layer = 0; layer < layers; layer++) {
            final int first = layer * 16;
            final int[] texels = cube ? Buf.ints(Tex.level(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + layer, texture, 0, GL11.GL_RGBA, UB, 64))
                : Arrays.copyOfRange(Buf.ints(Tex.level(kind, texture, 0, GL11.GL_RGBA, UB, layers * 64)), first, first + 16);
            Tex.assertAll(rgba((layer + 1) * 40, 255, 0, 255), texels, "layer " + layer);
        }
    }
}
