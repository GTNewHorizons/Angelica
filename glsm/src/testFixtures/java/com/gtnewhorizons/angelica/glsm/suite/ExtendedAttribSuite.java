package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.UvTangentHandler;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import net.minecraft.client.renderer.Tessellator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class ExtendedAttribSuite extends GlSuite {

    public static final String TANGENT_VS = "layout(location = 0) in vec3 a_pos;\nlayout(location = 2) in vec2 a_uv;\nlayout(location = 13) in vec4 at_tangent;\nout vec4 v_tangent;\n"
        + "void main() { v_tangent = at_tangent; gl_Position = vec4(a_pos, 1.0); }\n";
    public static final String TANGENT_FS = "in vec4 v_tangent;\nout vec4 color;\nvoid main() { color = vec4(v_tangent.xyz, 1.0); }\n";

    private static final int STRIDE = 5 * Float.BYTES;
    private static final int RAW_VERTEX_INTS = 8;
    private static final int TANGENT = ImmediateExtendedAttribHandler.LOC_TANGENT;
    private static final int STREAMING_FRAMES = 20;
    private static final int VERTICES_PER_FRAME = 1 << 16;

    private static final float[] QUAD = {-1, -1, 0, 0, 0, 1, -1, 0, 1, 0, 1, 1, 0, 1, 1, -1, 1, 0, 0, 1};
    private static final float[] MIRRORED_QUAD = {-1, -1, 0, 1, 0, 1, -1, 0, 0, 0, 1, 1, 0, 0, 1, -1, 1, 0, 1, 1};
    private static final float[] TRIANGLES = {-1, -1, 0, 0, 0, 1, -1, 0, 1, 0, 1, 1, 0, 1, 1, -1, -1, 0, 0, 0, 1, 1, 0, 1, 1, -1, 1, 0, 0, 1};

    private ImmediateExtendedAttribHandler previousHandler;
    private Draw.Target target;
    private int program;

    @BeforeEach
    final void installHandler() {
        FfpExtendedAttribs.reset();
        previousHandler = UvTangentHandler.install();
        target = draw.target();
        program = programs.link(TANGENT_VS, TANGENT_FS);
    }

    @AfterEach
    final void restoreHandler() {
        GLSMHooks.immediateExtendedHandler = previousHandler;
        FfpExtendedAttribs.reset();
    }

    private static void nextFrame() {
        backend().nextFrame();
        GLSMDraws.glFinish();
        FfpExtendedAttribs.endFrame();
    }

    private int[] picture(Runnable drawCall) {
        target.bind();
        Tex.clear(0.0f, 0.0f, 0.0f, 1.0f);
        GLSMPrograms.glUseProgram(program);
        drawCall.run();
        return target.read();
    }

    private void assertShows(int color, Runnable drawCall, String what) {
        Tex.assertAll(color, picture(drawCall), what);
    }

    private void point(int buffer) {
        draw.array();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMVertexInput.glVertexPointer(3, GL11.GL_FLOAT, STRIDE, 0L);
        GLSMVertexInput.glTexCoordPointer(2, GL11.GL_FLOAT, STRIDE, 3L * Float.BYTES);
        GLSMVertexInput.glEnableClientState(GL11.GL_VERTEX_ARRAY);
        GLSMVertexInput.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private int model(float[] vertices) {
        final int buffer = buf.gen();
        upload(buffer, vertices, GL15.GL_STATIC_DRAW);
        point(buffer);
        return buffer;
    }

    private static ByteBuffer data(float[] vertices) {
        return Buf.words(Buf.bits(vertices));
    }

    private static void upload(int buffer, float[] vertices, int usage) {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data(vertices), usage);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private static void drawQuad() {
        GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, 4);
    }

    enum Shape { QUADS, TRIANGLES, INDEXED_QUADS }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Shape.class)
    void aBuffersFirstDrawShowsItsTangent(Shape shape) {
        model(shape == Shape.TRIANGLES ? TRIANGLES : QUAD);
        if (shape == Shape.INDEXED_QUADS) indices(0, 1, 2, 2, 3, 0);
        assertShows(GREEN, () -> {
            switch (shape) {
                case QUADS -> drawQuad();
                case TRIANGLES -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
                case INDEXED_QUADS -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L);
            }
        }, "the first draw");
    }

    private void indices(int... indices) {
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buf.gen());
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, Buf.words(indices), GL15.GL_STATIC_DRAW);
    }

    @ParameterizedTest(name = "all of it: {0}")
    @ValueSource(booleans = {true, false})
    void newContentShowsItsTangentAtOnce(boolean all) {
        final int buffer = model(QUAD);
        assertShows(GREEN, ExtendedAttribSuite::drawQuad, "the old content");
        if (all) upload(buffer, MIRRORED_QUAD, GL15.GL_STATIC_DRAW);
        else Buf.write(buffer, 0L, data(MIRRORED_QUAD));
        assertShows(BLUE, ExtendedAttribSuite::drawQuad, "the new content");
    }

    enum Unseen { STREAMED, MAPPED, COPIED, READ_INTO }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Unseen.class)
    void aBufferWithoutACopyReadsNeutralArrays(Unseen how) {
        final int buffer = model(QUAD);
        assertShows(GREEN, ExtendedAttribSuite::drawQuad, "the uploaded content");
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        switch (how) {
            case STREAMED -> upload(buffer, MIRRORED_QUAD, GL15.GL_STREAM_DRAW);
            case MAPPED -> {
                GLSMBuffers.glMapBufferRange(GL15.GL_ARRAY_BUFFER, 0L, 4L * STRIDE, GL30.GL_MAP_WRITE_BIT).put(data(MIRRORED_QUAD));
                GLSMBuffers.glUnmapBuffer(GL15.GL_ARRAY_BUFFER);
            }
            case READ_INTO -> {
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
                GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L * STRIDE - 4L);
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            }
            case COPIED -> Buf.copy(buf.filled(data(MIRRORED_QUAD)), 0L, buffer, 0L, 4L * STRIDE);
        }
        GLSMCurrentAttribs.glVertexAttrib4f(TANGENT, 0.0f, 0.0f, 1.0f, 1.0f);
        assertShows(RED, ExtendedAttribSuite::drawQuad, "the unseen content");
        upload(buffer, MIRRORED_QUAD, GL15.GL_STATIC_DRAW);
        assertShows(BLUE, ExtendedAttribSuite::drawQuad, "the content uploaded again");
    }

    @Test
    void aFrameBuildsOnlySoManyVertices() {
        final float[] many = new float[VERTICES_PER_FRAME * 5];
        System.arraycopy(QUAD, 0, many, 0, QUAD.length);
        model(many);
        assertShows(GREEN, () -> GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, VERTICES_PER_FRAME), "the large model");
        model(QUAD);
        assertShows(RED, ExtendedAttribSuite::drawQuad, "a model past the limit");
        nextFrame();
        assertShows(GREEN, ExtendedAttribSuite::drawQuad, "the same model in the next frame");
    }

    @Test
    void aBufferUploadedEveryFrameKeepsTheExtendedArrays() {
        final int buffer = model(QUAD);
        assertShows(GREEN, ExtendedAttribSuite::drawQuad, "before the uploads");
        final int stride = GLSMQueries.glGetVertexAttribi(TANGENT, GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE);
        for (int frame = 0; frame < STREAMING_FRAMES; frame++) {
            nextFrame();
            upload(buffer, QUAD, GL15.GL_STATIC_DRAW);
            picture(ExtendedAttribSuite::drawQuad);
        }
        nextFrame();
        upload(buffer, QUAD, GL15.GL_STATIC_DRAW);
        point(buffer);
        GLSMCurrentAttribs.glVertexAttrib4f(TANGENT, 0.0f, 0.0f, 1.0f, 1.0f);
        assertShows(RED, ExtendedAttribSuite::drawQuad, "the draw from the streaming buffer");
        assertEquals(stride, GLSMQueries.glGetVertexAttribi(TANGENT, GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE), "the tangent stride of the streaming draw");
    }

    private static int[] rawStrip() {
        final int[] raw = new int[4 * RAW_VERTEX_INTS];
        for (int v = 0; v < 4; v++) {
            final int corner = v ^ (v >> 1);
            for (int i = 0; i < 5; i++) raw[v * RAW_VERTEX_INTS + i] = Float.floatToRawIntBits(QUAD[corner * 5 + i]);
        }
        return raw;
    }

    private static void drawPacked(int[] raw, int mode) {
        final VertexFormat format = DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL;
        final ByteBuffer vertices = ByteBuffer.allocateDirect(4 * format.getVertexSize()).order(ByteOrder.nativeOrder());
        format.writeToBuffer(vertices, raw, raw.length);
        vertices.flip();
        TessellatorStreamingDrawer.drawPacked(vertices, mode, format.getVertexFlags(), 4);
    }

    private static void drawTessellator(int[] raw, int mode) {
        final Tessellator tessellator = new Tessellator();
        tessellator.rawBuffer = raw;
        tessellator.rawBufferSize = raw.length;
        tessellator.rawBufferIndex = raw.length;
        tessellator.vertexCount = 4;
        tessellator.drawMode = mode;
        tessellator.hasTexture = true;
        tessellator.hasColor = true;
        tessellator.hasNormals = true;
        tessellator.hasBrightness = true;
        tessellator.isDrawing = true;
        TessellatorStreamingDrawer.draw(tessellator);
    }

    @ParameterizedTest(name = "packed: {0}")
    @ValueSource(booleans = {true, false})
    void aTexturedTessellatorStripReadsNeutralArrays(boolean packed) {
        final int[] raw = rawStrip();
        GLSMCurrentAttribs.glVertexAttrib4f(TANGENT, 0.0f, 0.0f, 1.0f, 1.0f);
        final Runnable drawCall = packed ? () -> drawPacked(raw, GL11.GL_TRIANGLE_STRIP) : () -> drawTessellator(raw, GL11.GL_TRIANGLE_STRIP);
        assertShows(RED, drawCall, "the strip");
    }

    @Test
    void aListCompiledWithoutAProgramShowsItsTangent() {
        final int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            GLSMDraws.glBegin(GL11.GL_QUADS);
            for (int v = 0; v < QUAD.length; v += 5) {
                GLSMCurrentAttribs.glTexCoord2f(QUAD[v + 3], QUAD[v + 4]);
                GLSMDraws.glVertex3f(QUAD[v], QUAD[v + 1], QUAD[v + 2]);
            }
            GLSMDraws.glEnd();
            GLSMDraws.glEndList();
            assertShows(GREEN, () -> GLSMDraws.glCallList(list), "the list called with the program bound");
        } finally {
            GLSMDraws.glDeleteLists(list, 1);
        }
    }
}
