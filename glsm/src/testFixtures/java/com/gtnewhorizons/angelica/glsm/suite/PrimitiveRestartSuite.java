package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.elements;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.command;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.hex;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class PrimitiveRestartSuite extends DrawRows {

    private static final int[] BOTH_TRIANGLES = pixels(3, 3, 28, 28);
    private static final int[] TRIANGLES_AND_BRIDGE = pixels(3, 3, 28, 28, 28, 3);
    private static final int[] BETWEEN_THE_TRIANGLES = pixels(28, 3, 11, 11, 20, 4);

    private static int[] splitVertices(int bridgeVertex) {
        final int[] vertices = Arrays.copyOf(corners(0, 0, 13, 0, 0, 13, 32, 32, 19, 32, 32, 19), (bridgeVertex + 1) * 2);
        vertices[bridgeVertex * 2] = 60;
        vertices[bridgeVertex * 2 + 1] = 4;
        return vertices;
    }

    private static Scene split(String name, Need need, int bridgeVertex, boolean joined, Consumer<DrawRows> gl) {
        return new Scene(name, need, splitVertices(bridgeVertex), gl, joined ? TRIANGLES_AND_BRIDGE : BOTH_TRIANGLES, joined ? pixels() : BETWEEN_THE_TRIANGLES);
    }

    private static Scene split(String name, int bridgeVertex, boolean joined, Consumer<DrawRows> gl) {
        return split(name, null, bridgeVertex, joined, gl);
    }

    private static Scene fixed(String name, int type, int index, int bridgeVertex) {
        return split(name, Need.GL_43, bridgeVertex, false, t -> {
            GLSMEnable.glEnable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
            t.elements(STRIP, type, 0, 1, 2, index, 3, 4, 5);
        });
    }

    private static int[] withLast(int[] vertices, int x, int y) {
        final int[] out = Arrays.copyOf(vertices, 65536 * 2);
        out[65535 * 2] = x;
        out[65535 * 2 + 1] = y;
        return out;
    }

    static Stream<Scene> restarts() {
        return Stream.of(
            fixed("the fixed index, 8 bit", UB, 0xFF, 0xFF),
            fixed("the fixed index, 16 bit", US, 0xFFFF, 0xFFFF),
            fixed("the fixed index, 32 bit", UI, -1, 6),
            split("the restart index, 8 bit", 6, false, t -> cut(t, STRIP, UB, 6, 0, 1, 2, 6, 3, 4, 5)),
            split("the restart index, 16 bit", 6, false, t -> cut(t, STRIP, US, 6, 0, 1, 2, 6, 3, 4, 5)),
            split("the restart index, 32 bit", 6, false, t -> cut(t, STRIP, UI, 6, 0, 1, 2, 6, 3, 4, 5)),
            new Scene("the fixed index wins over the restart index", Need.GL_43, withLast(splitVertices(6), 4, 60), t -> {
                GLSMEnable.glEnable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
                cut(t, STRIP, US, 6, 0, 1, 2, 0xFFFF, 2, 6, 3, 4, 5);
            }, TRIANGLES_AND_BRIDGE, pixels(3, 20)),
            split("a restart index the type cannot hold", 6, true, t -> cut(t, STRIP, UB, 0x106, 0, 1, 2, 6, 3, 4, 5)),
            split("the restart index while restart is off", 6, true, t -> {
                GLSMDraws.glPrimitiveRestartIndex(6);
                t.elements(STRIP, US, 0, 1, 2, 6, 3, 4, 5);
            }),
            split("the largest index is a vertex, 8 bit", 0xFF, true, t -> t.elements(STRIP, UB, 0, 1, 2, 0xFF, 3, 4, 5)),
            new Scene("the largest index is a vertex of a fan", null, withLast(splitVertices(6), 60, 4), t -> t.elements(GL11.GL_TRIANGLE_FAN, US, 0xFFFF, 0, 1, 2, 0xFFFF, 3, 4, 5), pixels(16, 2), pixels()),
            split("the largest index beside the drawn ones", 6, true, t -> {
                t.indices(US, 0xFFFF, 0, 1, 2, 6, 3, 4, 5, 0xFFFF);
                GLSMDraws.glDrawElements(STRIP, 7, US, 2L);
            }),
            new Scene("the index is compared before the base vertex", null, splitVertices(6), t -> {
                restart(6);
                t.indices(US, 0, 1, 2, 3);
                GLSMDraws.glDrawElementsBaseVertex(STRIP, 4, US, 0L, 3);
            }, pixels(28, 28, 29, 4), pixels(3, 3)),
            split("an indirect draw restarts", Need.MULTI_DRAW_INDIRECT, 6, false, t -> {
                restart(6);
                indirectStrip(t, 0, 1, 2, 6, 3, 4, 5);
            }),
            split("a fan starts again after the cut", 6, false, t -> cut(t, GL11.GL_TRIANGLE_FAN, US, 6, 0, 1, 2, 6, 3, 4, 5)),
            split("a cut in a list drops the unfinished triangle", 6, false, t -> cut(t, T, US, 6, 0, 1, 2, 1, 2, 6, 3, 4, 5)),
            split("the fixed index in a list, 8 bit", Need.GL_43, 6, false, t -> {
                GLSMEnable.glEnable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
                t.elements(T, UB, 0, 1, 2, 1, 0xFF, 3, 4, 5);
            }));
    }

    static Stream<Scene> largest() {
        final int[] line = withLast(pixels(0, 33, 64, 33), 32, 33);
        return Stream.of(
            split("16 bit", 0xFFFF, true, t -> t.elements(STRIP, US, 0, 1, 2, 0xFFFF, 3, 4, 5)),
            split("beside another restart index", 0xFFFF, true, t -> cut(t, STRIP, US, 100, 0, 1, 2, 0xFFFF, 3, 4, 5, 100, 0, 1, 2)),
            split("in client memory", 0xFFFF, true, t -> GLSMDraws.glDrawElements(STRIP, Buf.elements(US, 0, 1, 2, 0xFFFF, 3, 4, 5).asShortBuffer())),
            split("through a negative base vertex", 6, true, t -> {
                t.indices(US, 65529, 65530, 65531, 65535, 65532, 65533, 65534);
                GLSMDraws.glDrawElementsBaseVertex(STRIP, 7, US, 0L, -65529);
            }),
            split("in a multi draw", 0xFFFF, true, t -> {
                t.indices(US, 0, 1, 2, 0xFFFF, 3, 4, 5);
                multiElements(STRIP, US, new int[] {3, 7}, new long[2], new int[2], 2);
            }),
            split("in an indirect draw", Need.MULTI_DRAW_INDIRECT, 0xFFFF, true, t -> indirectStrip(t, 0, 1, 2, 0xFFFF, 3, 4, 5)),
            new Scene("of a line strip", null, line, t -> t.elements(GL11.GL_LINE_STRIP, US, 0, 0xFFFF, 1), pixels(4, 16, 28, 16), pixels(4, 12)));
    }

    private static void cut(DrawRows t, int mode, int type, int index, int... indices) {
        restart(index);
        t.elements(mode, type, indices);
    }

    private static void indirectStrip(DrawRows t, int... indices) {
        t.indices(US, indices);
        t.buf.bound(COMMANDS, command(indices.length, 1, 0, 0, 0));
        GLSMDraws.glMultiDrawElementsIndirect(STRIP, US, 0L, 1, 0);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restarts")
    void onlyTheRestartIndexCuts(Scene scene) {
        drawScene(scene);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("largest")
    void theLargestIndexIsAVertex(Scene scene) {
        drawScene(scene);
    }

    private enum Reader {
        RESTART(T, UI), LARGEST(STRIP, US), FLAT(T, US);

        final int mode;
        final int type;

        Reader(int mode, int type) {
            this.mode = mode;
            this.type = type;
        }

        int[] cell(int cell) {
            final int v = cell * CELL;
            return switch (this) {
                case RESTART -> new int[] {v, v + 1, v + 2, v, 100, v + 3, v + 4, v + 5};
                case LARGEST -> new int[] {v, v + 1, v + 5, cell == 4 ? 0xFFFF : v + 2};
                case FLAT -> new int[] {v, v + 1, v + 2, v + 3, v + 4, v + 5};
            };
        }
    }

    private record Write(String name, Need need, IndexWrite gl) {
        @Override public String toString() { return name; }
    }

    private interface IndexWrite {
        void to(PrimitiveRestartSuite suite, ByteBuffer indices);
    }

    private static ByteBuffer half(ByteBuffer data, int half) {
        final int size = data.capacity() / 2;
        final ByteBuffer out = BufferUtils.createByteBuffer(size);
        for (int i = 0; i < size; i++) out.put(i, data.get(half * size + i));
        return out;
    }

    private static void writeMapped(int target, long offset, ByteBuffer data, int access) {
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(target, offset, data.capacity(), GL30.GL_MAP_WRITE_BIT | access);
        for (int i = 0; i < data.capacity(); i++) mapped.put(i, data.get(i));
        if ((access & GL30.GL_MAP_FLUSH_EXPLICIT_BIT) != 0) GLSMBuffers.glFlushMappedBufferRange(target, 0L, data.capacity());
        GLSMBuffers.glUnmapBuffer(target);
    }

    private static void subData(ByteBuffer first, ByteBuffer second) {
        GLSMBuffers.glBufferSubData(ELEMENTS, 0L, first);
        GLSMBuffers.glBufferSubData(ELEMENTS, first.capacity(), second);
    }

    static Stream<Write> writes() {
        return Stream.of(
            new Write("glBufferSubData", null, (t, data) -> GLSMBuffers.glBufferSubData(ELEMENTS, 0L, data)),
            new Write("glBufferData", null, (t, data) -> GLSMBuffers.glBufferData(ELEMENTS, data, GL15.GL_STATIC_DRAW)),
            new Write("an empty store and two halves", null, (t, data) -> {
                GLSMBuffers.glBufferData(ELEMENTS, (long) data.capacity(), GL15.GL_STATIC_DRAW);
                subData(half(data, 0), half(data, 1));
            }),
            new Write("another buffer", null, (t, data) -> GLSMBuffers.glBindBuffer(ELEMENTS, t.buf.filled(data))),
            new Write("the array target", null, (t, data) -> {
                GLSMBuffers.glBindBuffer(ARRAY, elementBuffer());
                GLSMBuffers.glBufferSubData(ARRAY, 0L, data);
            }),
            new Write("two maps, the first invalidates", null, (t, data) -> {
                writeMapped(ELEMENTS, 0L, half(data, 0), GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
                writeMapped(ELEMENTS, data.capacity() / 2, half(data, 1), 0);
            }),
            new Write("a map with explicit flushes", null, (t, data) -> writeMapped(ELEMENTS, 0L, data, GL30.GL_MAP_FLUSH_EXPLICIT_BIT)),
            new Write("a persistent map", Need.BUFFER_STORAGE, (t, data) -> {
                final ByteBuffer mapped = t.persistentMap(ELEMENTS, Buf.direct(Buf.read(elementBuffer(), 0L, data.capacity())));
                t.redraw.run();
                GLSMDraws.glFinish();
                for (int i = 0; i < data.capacity(); i++) mapped.put(i, data.get(i));
            }),
            new Write("a map of the unpack target", null, (t, data) -> {
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, elementBuffer());
                writeMapped(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, data, 0);
            }),
            new Write("glCopyBufferSubData", null, (t, data) -> {
                final int from = t.buf.filled(data);
                Buf.copy(from, 0L, elementBuffer(), 0L, data.capacity() / 2);
                Buf.copy(from, data.capacity() / 2, elementBuffer(), data.capacity() / 2, data.capacity() / 2);
            }),
            new Write("glNamedBufferData", Need.GL_45, (t, data) -> GLSMBuffers.glNamedBufferData(elementBuffer(), data, GL15.GL_STATIC_DRAW)),
            new Write("an empty store by name and two halves", Need.GL_45, (t, data) -> {
                GLSMBuffers.glNamedBufferData(elementBuffer(), (long) data.capacity(), GL15.GL_STATIC_DRAW);
                subData(half(data, 0), half(data, 1));
            }),
            new Write("while restart is off", null, (t, data) -> {
                final boolean restart = GLSMEnable.glIsEnabled(GL31.GL_PRIMITIVE_RESTART);
                GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
                GLSMBuffers.glBufferSubData(ELEMENTS, 0L, data);
                if (restart) GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
            }),
            new Write("glReadPixels", null, (t, data) -> {
                final int width = data.capacity() / 4;
                t.tex.reads(t.tex.filled(GL11.GL_RGBA8, width, 1, Buf.ints(Buf.bytes(data))));
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, elementBuffer());
                GLSMFramebuffer.glReadPixels(0, 0, width, 1, GL11.GL_RGBA, UB, 0L);
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            }),
            new Write("a dispatch", Need.COMPUTE, (t, data) -> t.copyByShader(t.buf.filled(data), elementBuffer(), data.capacity() / 4)));
    }

    static Stream<Arguments> indexWrites() {
        return writes().flatMap(write -> Stream.of(Arguments.of(write, Reader.RESTART), Arguments.of(write, Reader.FLAT)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("indexWrites")
    void theNextDrawReadsTheNewIndices(Write write, Reader reader) {
        rewrite(write, reader);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writes")
    void aLargestIndexWrittenAfterADrawIsAVertex(Write write) {
        rewrite(write, Reader.LARGEST);
    }

    private Runnable redraw;

    private void rewrite(Write write, Reader reader) {
        if (write.need != null) require(write.need);
        cells();
        final double[] cells = cellVertices();
        final float[] vertices = new float[65536 * 2];
        for (int i = 0; i < cells.length; i++) vertices[i] = (float) cells[i];
        vertices[65535 * 2] = 5;
        vertices[65535 * 2 + 1] = 1;
        attribute(0, 2, vertices);
        if (reader == Reader.FLAT) use(VERTEX_ID_VS, FLAT_FS);
        if (reader == Reader.RESTART) restart(100);
        final int count = reader.cell(1).length;
        elements(reader.mode, reader.type, reader.cell(1));
        redraw = () -> GLSMDraws.glDrawElements(reader.mode, count, reader.type, 0L);
        write.gl.to(this, Buf.elements(reader.type, reader.cell(4)));
        redraw.run();
        final int[] texels = target.read();
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                final int provoking = x * CELL + (y < HEIGHT / 2 ? 2 : 5);
                final int expected = x != 1 && x != 4 ? 0 : reader == Reader.FLAT ? rgba(provoking, 255, 255, 255) : WHITE;
                assertEquals(hex(expected), hex(texels[y * WIDTH + x]), "(" + x + ", " + y + ")");
            }
        }
    }

    private void copyByShader(int from, int to, int words) {
        final int program = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GLSMBuffers.glBindBufferBase(STORAGE, 0, from);
        GLSMBuffers.glBindBufferBase(STORAGE, 1, to);
        Programs.dispatch(programs.compute("""
            layout(local_size_x = 1) in;
            layout(std430, binding = 0) readonly buffer From { uint a[]; };
            layout(std430, binding = 1) buffer To { uint b[]; };
            void main() { b[gl_WorkGroupID.x] = a[gl_WorkGroupID.x]; }
            """), words, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_ELEMENT_ARRAY_BARRIER_BIT);
        GLSMPrograms.glUseProgram(program);
    }
}
