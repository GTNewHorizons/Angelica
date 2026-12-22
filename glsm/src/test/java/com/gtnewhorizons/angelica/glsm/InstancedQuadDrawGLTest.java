package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class InstancedQuadDrawGLTest {

    private static final String VS = "#version 330 core\nlayout(location=0) in vec2 aPos;\nvoid main(){ gl_Position = vec4(aPos, 0.0, 1.0); }\n";
    private static final String FS = "#version 330 core\nout vec4 o;\nvoid main(){ o = vec4(1.0); }\n";

    private int program;
    private int vbo;
    private int ebo;

    @BeforeEach
    void setup() {
        program = GlTestSupport.program(VS, FS);
        GLSMPrograms.glUseProgram(program);

        final FloatBuffer verts = BufferUtils.createFloatBuffer(8);
        verts.put(new float[] {0, 0, 1, 0, 1, 1, 0, 1}).flip();
        vbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, verts, GL15.GL_STATIC_DRAW);
        GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);

        final IntBuffer idx = BufferUtils.createIntBuffer(4);
        idx.put(new int[] {0, 1, 2, 3}).flip();
        ebo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, idx, GL15.GL_STATIC_DRAW);
    }

    @AfterEach
    void cleanup() {
        GLSMPrograms.glUseProgram(0);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        if (vbo != 0) GLSMBuffers.glDeleteBuffers(vbo);
        if (ebo != 0) GLSMBuffers.glDeleteBuffers(ebo);
    }

    static Stream<Arguments> draws() {
        return Stream.of(
            draw("GL_QUADS instanced array draw must be emulated, not rejected", ebo -> GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, 4, 3)),
            draw("non-quad instanced array draw passes through cleanly", ebo -> {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 3);
            }),
            draw("GL_QUADS instanced element draw must be emulated, not rejected", ebo -> {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                GLSMDraws.glDrawElementsInstanced(GL11.GL_QUADS, 4, GL11.GL_UNSIGNED_INT, 0L, 3);
            }));
    }

    private static Arguments draw(String name, IntConsumer body) {
        return Arguments.of(name, body);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("draws")
    void instancedDrawRaisesNoGlError(String name, IntConsumer draw) {
        draw.accept(ebo);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), name);
    }

    private static final int VIEW = 64;
    private static final int DUMMY_VERTS = 4;
    private static final int[] PROBE_X = {16, 32, 48};
    private static final float[] TWO_QUADS = {
        0, 0, 0, 0, 0, 0, 0, 0,
        -0.9f, -0.9f, -0.1f, -0.9f, -0.1f, 0.9f, -0.9f, 0.9f,
        0.1f, -0.9f, 0.9f, -0.9f, 0.9f, 0.9f, 0.1f, 0.9f};

    private static void indices(int... values) {
        final IntBuffer data = BufferUtils.createIntBuffer(values.length);
        data.put(values).flip();
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
    }

    private static IntBuffer ints(int... values) {
        final IntBuffer data = BufferUtils.createIntBuffer(values.length);
        data.put(values).flip();
        return data;
    }

    static Stream<Arguments> quadPrimitiveDraws() {
        return Stream.of(
            draw("X..", "glDrawElements GL_TRIANGLES with client indices", ebo -> {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, ints(4, 5, 6, 4, 6, 7));
            }),
            draw("X.X", "glDrawElementsBaseVertex GL_QUADS", ebo -> {
                indices(0, 1, 2, 3, 4, 5, 6, 7);
                GLSMDraws.glDrawElementsBaseVertex(GL11.GL_QUADS, 8, GL11.GL_UNSIGNED_INT, 0L, DUMMY_VERTS);
            }),
            draw("X.X", "glDrawRangeElements GL_QUADS", ebo -> {
                indices(4, 5, 6, 7, 8, 9, 10, 11);
                GLSMDraws.glDrawRangeElements(GL11.GL_QUADS, 4, 11, 8, GL11.GL_UNSIGNED_INT, 0L);
            }),
            draw("X.X", "glMultiDrawArrays GL_QUADS", ebo -> {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                GLSMDraws.glMultiDrawArrays(GL11.GL_QUADS, ints(4, 8), ints(4, 4));
            }),
            draw("X.X", "glMultiDrawElementsBaseVertex GL_QUADS", ebo -> {
                indices(0, 1, 2, 3, 4, 5, 6, 7);
                final IntBuffer counts = ints(4, 4);
                final LongBuffer offsets = BufferUtils.createLongBuffer(2);
                offsets.put(0L).put(4L * Integer.BYTES).flip();
                final IntBuffer bases = ints(DUMMY_VERTS, DUMMY_VERTS);
                GLSMDraws.glMultiDrawElementsBaseVertex(GL11.GL_QUADS, MemoryUtilities.memAddress(counts), GL11.GL_UNSIGNED_INT,
                    MemoryUtilities.memAddress(offsets), 2, MemoryUtilities.memAddress(bases));
            }),
            draw("X.X", "glMultiDrawElementsIndirect GL_QUADS", ebo -> {
                assumeTrue(RenderSystem.supportsMultiDrawIndirect(), "multi draw indirect needs GL 4.3 or ARB_multi_draw_indirect");
                indices(0, 1, 2, 3, 4, 5, 6, 7);
                final int indirect = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirect);
                GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, ints(4, 1, 0, DUMMY_VERTS, 0, 4, 1, 4, DUMMY_VERTS, 0), GL15.GL_STATIC_DRAW);
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_QUADS, GL11.GL_UNSIGNED_INT, 0L, 2, 0);
                GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
                GLSMBuffers.glDeleteBuffers(indirect);
            }),
            draw("X.X", "glMultiDrawElementsIndirectCount GL_QUADS", ebo -> {
                assumeTrue(GLStateManager.capabilities.GL_ARB_indirect_parameters, "indirect count draws need GL 4.6 or ARB_indirect_parameters");
                indices(0, 1, 2, 3, 4, 5, 6, 7);
                final int indirect = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirect);
                GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, ints(4, 1, 0, DUMMY_VERTS, 0, 4, 1, 4, DUMMY_VERTS, 0), GL15.GL_STATIC_DRAW);
                final int parameters = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(GLSMQueries.GL_PARAMETER_BUFFER, parameters);
                GLSMBuffers.glBufferData(GLSMQueries.GL_PARAMETER_BUFFER, ints(2), GL15.GL_STATIC_DRAW);
                GLSMDraws.glMultiDrawElementsIndirectCount(GL11.GL_QUADS, GL11.GL_UNSIGNED_INT, 0L, 0L, 4, 0);
                GLSMBuffers.glBindBuffer(GLSMQueries.GL_PARAMETER_BUFFER, 0);
                GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
                GLSMBuffers.glDeleteBuffers(parameters);
                GLSMBuffers.glDeleteBuffers(indirect);
            }),
            draw("XX.", "glDrawElementsBaseVertex GL_QUAD_STRIP", ebo -> {
                indices(0, 3, 1, 2, 4, 7);
                GLSMDraws.glDrawElementsBaseVertex(GL11.GL_QUAD_STRIP, 6, GL11.GL_UNSIGNED_INT, 0L, DUMMY_VERTS);
            }),
            draw("X..", "glDrawElementsBaseVertex GL_POLYGON", ebo -> {
                indices(0, 1, 2, 3);
                GLSMDraws.glDrawElementsBaseVertex(GL11.GL_POLYGON, 4, GL11.GL_UNSIGNED_INT, 0L, DUMMY_VERTS);
            }));
    }

    private static Arguments draw(String lit, String name, IntConsumer body) {
        return Arguments.of(lit, name, body);
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("quadPrimitiveDraws")
    void quadPrimitiveDrawsRenderAndRaiseNoGlError(String lit, String name, IntConsumer draw) {
        final FloatBuffer verts = BufferUtils.createFloatBuffer(TWO_QUADS.length);
        verts.put(TWO_QUADS).flip();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, verts, GL15.GL_STATIC_DRAW);
        GLSMRasterizer.glViewport(0, 0, VIEW, VIEW);
        GLSMRasterizer.disableCull();
        GLSMBlend.glClearColor(0f, 0f, 0f, 1f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GlTestSupport.drainErrors();

        draw.accept(ebo);

        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), name + " must raise no GL error");
        for (int i = 0; i < PROBE_X.length; i++) {
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(PROBE_X[i], VIEW / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(lit.charAt(i) == 'X' ? 0xFF : 0, pixel.get(0) & 0xFF, name + " red at x=" + PROBE_X[i]);
        }
    }
}
