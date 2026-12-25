package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.WHITE_FS;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.hex;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;

abstract class DrawRows extends GlSuite {

    static final int T = GL11.GL_TRIANGLES;
    static final int STRIP = GL11.GL_TRIANGLE_STRIP;
    static final int QUADS = GL11.GL_QUADS;
    static final int UI = GL11.GL_UNSIGNED_INT;
    static final int US = GL11.GL_UNSIGNED_SHORT;
    static final int UB = GL11.GL_UNSIGNED_BYTE;
    static final int ARRAY = GL15.GL_ARRAY_BUFFER;
    static final int ELEMENTS = GL15.GL_ELEMENT_ARRAY_BUFFER;
    static final int COMMANDS = GL40.GL_DRAW_INDIRECT_BUFFER;
    static final int STORAGE = GL43.GL_SHADER_STORAGE_BUFFER;

    static final int WIDTH = 16;
    static final int HEIGHT = 4;
    static final int CELLS = 8;
    static final int CELL = 6;
    static final int CORNERS = CELLS * CELL;
    static final int NOTHING = 0;
    static final int BLACK = rgba(0, 0, 0, 255);

    static final String CELL_VS = """
        layout(location = 0) in vec2 cell;
        layout(location = 1) in float shift;
        void main() { gl_Position = vec4((cell.x + shift) / 8.0 - 1.0, cell.y, 0.0, 1.0); }
        """;
    static final String FLAT_FS = "flat in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n";
    static final String VERTEX_ID_VS = """
        layout(location = 0) in vec2 cell;
        flat out vec4 v_color;
        void main() { gl_Position = vec4(cell.x / 8.0 - 1.0, cell.y, 0.0, 1.0); v_color = vec4(float(gl_VertexID) / 255.0, 1.0, 1.0, 1.0); }
        """;

    Draw.Target target;
    int cellBuffer;

    static double[] cellVertices() {
        final double[][] corners = {{0, -1}, {1, -1}, {1, 1}, {0, -1}, {1, 1}, {0, 1}, {0, -1}, {1, -1}, {1, 1}, {0, 1}};
        final double[] out = new double[CELLS * (CELL + 4) * 2];
        for (int i = 0; i < out.length / 2; i++) {
            final boolean corner = i >= CORNERS;
            final double[] at = corners[corner ? CELL + (i - CORNERS) % 4 : i % CELL];
            out[i * 2] = (corner ? (i - CORNERS) / 4 : i / CELL) + at[0];
            out[i * 2 + 1] = at[1];
        }
        return out;
    }

    void cells() {
        target = draw.target(GL11.GL_RGBA8, WIDTH, HEIGHT);
        Tex.clear(0);
        draw.array();
        final double[] vertices = cellVertices();
        final float[] floats = new float[vertices.length];
        for (int i = 0; i < floats.length; i++) floats[i] = (float) vertices[i];
        cellBuffer = attribute(0, 2, floats);
        attribute(1, 1, 0, 8, 0, 0, 0, 0, 0);
        GLSMVertexInput.glVertexAttribDivisor(1, 1);
        everyVertex(UI);
        use(CELL_VS, WHITE_FS);
    }

    int use(String vertex, String fragment) {
        final int program = programs.link(vertex, fragment);
        GLSMPrograms.glUseProgram(program);
        return program;
    }

    int attribute(int location, int size, float... values) {
        final int name = buf.bound(ARRAY, Buf.bits(values));
        pointer(location, size, GL11.GL_FLOAT, false, 0, 0L);
        return name;
    }

    static void pointer(int location, int size, int type, boolean normalized, int stride, long offset) {
        GLSMVertexInput.glVertexAttribPointer(location, size, type, normalized, stride, offset);
        GLSMVertexInput.glEnableVertexAttribArray(location);
    }

    static ByteBuffer doubles(double... values) {
        final ByteBuffer data = BufferUtils.createByteBuffer(values.length * Double.BYTES);
        for (int i = 0; i < values.length; i++) data.putDouble(i * Double.BYTES, values[i]);
        return data;
    }

    void doubles(int location, int size, double... values) {
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(doubles(values)));
        pointer(location, size, GL11.GL_DOUBLE, false, 0, 0L);
    }

    ByteBuffer persistentMap(int target, ByteBuffer data) {
        final int access = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        GLSMBuffers.glBindBuffer(target, buf.gen());
        GLSMBuffers.glBufferStorage(target, data, access);
        return GLSMBuffers.glMapBufferRange(target, 0L, data.capacity(), access).order(ByteOrder.nativeOrder());
    }

    void indices(int type, int... values) {
        GLSMBuffers.glBindBuffer(ELEMENTS, buf.gen());
        GLSMBuffers.glBufferData(ELEMENTS, Buf.elements(type, values), GL15.GL_STATIC_DRAW);
    }

    void everyVertex(int type) {
        indices(type, IntStream.range(0, CELLS * CELL).toArray());
    }

    void elements(int mode, int type, int... values) {
        indices(type, values);
        GLSMDraws.glDrawElements(mode, values.length, type, 0L);
    }

    static void multiElements(int mode, int type, int[] counts, long[] offsets, int[] baseVertices, int draws) {
        final int n = counts.length;
        final ByteBuffer data = BufferUtils.createByteBuffer(n * 16);
        for (int i = 0; i < n; i++) data.putLong(i * 8, offsets[i]).putInt(n * 8 + i * 4, counts[i]).putInt(n * 12 + i * 4, baseVertices[i]);
        final long memory = MemoryUtilities.memAddress(data);
        GLSMDraws.glMultiDrawElementsBaseVertex(mode, memory + n * 8L, type, memory, draws, memory + n * 12L);
    }

    static void restart(int index) {
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        GLSMDraws.glPrimitiveRestartIndex(index);
    }

    static int cells(int... cells) {
        int columns = 0;
        for (int cell : cells) columns |= 1 << cell;
        return columns;
    }

    void assertPainted(int expected) {
        final int[] texels = target.read();
        int columns = 0;
        for (int x = 0; x < WIDTH; x++) {
            for (int y = 1; y < HEIGHT; y++) assertEquals(hex(texels[x]), hex(texels[y * WIDTH + x]), "column " + x + " is painted in part");
            if (texels[x] != 0) columns |= 1 << x;
        }
        assertEquals(Integer.toBinaryString(expected), Integer.toBinaryString(columns));
    }

    record Row(String name, Need need, int expected, Consumer<DrawRows> gl) {
        @Override public String toString() { return name; }

        void run(DrawRows suite) {
            if (need != null) require(need);
            suite.cells();
            gl.accept(suite);
        }
    }

    static Row row(String name, int expected, Runnable gl) {
        return new Row(name, null, expected, t -> gl.run());
    }

    static Row row(String name, int expected, Consumer<DrawRows> gl) {
        return new Row(name, null, expected, gl);
    }

    static int elementBuffer() {
        return GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
    }

    record Scene(String name, Need need, int[] vertices, Consumer<DrawRows> gl, int[] lit, int[] dark) {
        @Override public String toString() { return name; }
    }

    static int[] pixels(int... values) {
        return values;
    }

    static int[] centers(int... pixels) {
        return Arrays.stream(pixels).map(p -> p * 2 + 1).toArray();
    }

    static int[] corners(int... pixels) {
        return Arrays.stream(pixels).map(p -> p * 2).toArray();
    }

    void drawScene(Scene scene) {
        if (scene.need != null) require(scene.need);
        target = draw.target();
        Tex.clear(BLACK);
        final float[] vertices = new float[scene.vertices.length];
        for (int i = 0; i < vertices.length; i++) vertices[i] = scene.vertices[i] / (float) TARGET_SIZE - 1f;
        draw.array(2, vertices);
        programs.color(RED);
        scene.gl.accept(this);
        final int[] texels = target.read();
        for (int i = 0; i < scene.lit.length; i += 2) assertTexel(RED, texels, scene.lit[i], scene.lit[i + 1], "covered");
        for (int i = 0; i < scene.dark.length; i += 2) assertTexel(BLACK, texels, scene.dark[i], scene.dark[i + 1], "not covered");
    }

    static void assertTexel(int expected, int[] texels, int x, int y, String what) {
        assertEquals(hex(expected), hex(texels[y * TARGET_SIZE + x]), what + " at (" + x + ", " + y + ")");
    }
}
