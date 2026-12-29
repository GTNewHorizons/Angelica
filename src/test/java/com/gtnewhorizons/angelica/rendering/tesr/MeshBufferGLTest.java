package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.UvTangentHandler;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizons.angelica.glsm.suite.ExtendedAttribSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.LIGHT_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.Y_INDEX;

@GLCoreTest
class MeshBufferGLTest {

    private static final String VERSION = "#version 330 core\n";

    private static final int WHITE = -1;
    private static final int LIT = 0x00F000F0;
    private static final int TOWARDS_VIEWER = 0x007F0000;
    private static final float[][] CORNERS = {{-1, -1, 0, 0}, {1, -1, 1, 0}, {1, 1, 1, 1}, {-1, 1, 0, 1}};

    private static final int SIZE = 32;
    private static final int UPLOADS = 12;

    private final MeshBuffer mesh = new MeshBuffer();
    private ImmediateExtendedAttribHandler previousHandler;
    private int program;

    @BeforeEach
    void installHandler() {
        FfpExtendedAttribs.reset();
        previousHandler = UvTangentHandler.install();
        program = GlTestSupport.program(VERSION + ExtendedAttribSuite.TANGENT_VS, VERSION + ExtendedAttribSuite.TANGENT_FS);
    }

    @AfterEach
    void cleanup() {
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(program);
        mesh.delete();
        GLSMHooks.immediateExtendedHandler = previousHandler;
        FfpExtendedAttribs.reset();
    }

    private static void uploadQuad(MeshBuffer mesh) {
        final int[] raw = new int[CORNERS.length * VERTEX_SIZE];
        for (int v = 0; v < CORNERS.length; v++) {
            final int vertex = v * VERTEX_SIZE;
            raw[vertex + X_INDEX] = Float.floatToRawIntBits(CORNERS[v][0]);
            raw[vertex + Y_INDEX] = Float.floatToRawIntBits(CORNERS[v][1]);
            raw[vertex + TEX_X_INDEX] = Float.floatToRawIntBits(CORNERS[v][2]);
            raw[vertex + TEX_Y_INDEX] = Float.floatToRawIntBits(CORNERS[v][3]);
            raw[vertex + COLOR_INDEX] = WHITE;
            raw[vertex + NORMAL_INDEX] = TOWARDS_VIEWER;
            raw[vertex + LIGHT_INDEX] = LIT;
        }
        final VertexFormat format = ExtendedVertexFormats.batch();
        final ByteBuffer data = BufferUtils.createByteBuffer(CORNERS.length * format.getVertexSize());
        format.writeToBuffer(data, raw, raw.length);
        data.flip();
        mesh.upload(format, GL11.GL_QUADS, data, CORNERS.length);
    }

    @Test
    void everyFrameOfAQuadUploadedAgainShowsItsTangent() {
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMPrograms.glUseProgram(program);
        for (int upload = 1; upload <= UPLOADS; upload++) {
            uploadQuad(mesh);
            Tex.clear(0.0f, 0.0f, 0.0f, 1.0f);
            mesh.render();
            Tex.assertAll(Tex.GREEN, Tex.readRgba(0, 0, SIZE, SIZE), "upload " + upload);
            GLSMDraws.glFinish();
            FfpExtendedAttribs.endFrame();
        }
    }
}
