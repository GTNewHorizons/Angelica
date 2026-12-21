package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCompatTest
class VertexAttribDefaultBridgeTest {

    private static final int COLOR_ATTRIB = 1;        // VertexFormatElement.Usage.COLOR
    private static final int PRIMARY_UV_ATTRIB = 2;   // VertexFormatElement.Usage.PRIMARY_UV
    private static final int SECONDARY_UV_ATTRIB = 3; // VertexFormatElement.Usage.SECONDARY_UV
    private static final int NORMAL_ATTRIB = 4;       // VertexFormatElement.Usage.NORMAL
    private static final float EPSILON = 1e-5f;

    private float[] getVertexAttrib4f(int index) {
        FloatBuffer buf = BufferUtils.createFloatBuffer(4);
        GL20.glGetVertexAttrib(index, GL20.GL_CURRENT_VERTEX_ATTRIB, buf);
        return new float[] { buf.get(0), buf.get(1), buf.get(2), buf.get(3) };
    }

    private void assertAttrib(int index, String label, float... expected) {
        final float[] actual = getVertexAttrib4f(index);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i], EPSILON, label + "[" + i + "]");
        }
    }

    @Test
    void testGlColor4fSetsVertexAttrib() {
        GLSMCurrentAttribs.glColor4f(0.5f, 0.25f, 0.75f, 0.8f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        assertAttrib(COLOR_ATTRIB, "color", 0.5f, 0.25f, 0.75f, 0.8f);
    }

    @Test
    void testGlNormal3fSetsVertexAttrib() {
        GLSMCurrentAttribs.glNormal3f(0.0f, 1.0f, 0.0f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        assertAttrib(NORMAL_ATTRIB, "normal", 0.0f, 1.0f, 0.0f);
    }

    @Test
    void testSetLightmapTextureCoordsOnUnit1SetsVertexAttrib() {
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 240.0f, 128.0f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        assertAttrib(SECONDARY_UV_ATTRIB, "lightmap", 240.0f, 128.0f, 0.0f, 1.0f);
    }

    @Test
    void testGlTexCoord2fSetsVertexAttrib() {
        // glTexCoord2f outside recording → sets default vertex attrib 2 (PRIMARY_UV)
        GLSMCurrentAttribs.glTexCoord2f(0.5f, 0.75f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        assertAttrib(PRIMARY_UV_ATTRIB, "texcoord", 0.5f, 0.75f);
    }

    @Test
    void testCacheDedup_SameColorTwice_AttribStillCorrect() {
        GLSMCurrentAttribs.glColor4f(0.3f, 0.6f, 0.9f, 1.0f);
        // Second call is a cache hit — changeColor not called.
        // Vertex attrib should still hold the correct value from the first call.
        GLSMCurrentAttribs.glColor4f(0.3f, 0.6f, 0.9f, 1.0f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        assertAttrib(COLOR_ATTRIB, "color after dedup", 0.3f, 0.6f, 0.9f, 1.0f);
    }

    @Test
    void testCompileMode_DoesNotSetVertexAttrib() {
        GLSMCurrentAttribs.glColor4f(0.1f, 0.2f, 0.3f, 1.0f);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, false, false, false);

        int listId = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(listId, GL11.GL_COMPILE);

        // Color during COMPILE should NOT reach changeColor (early return)
        GLSMCurrentAttribs.glColor4f(0.9f, 0.8f, 0.7f, 0.6f);

        assertAttrib(COLOR_ATTRIB, "color unchanged during COMPILE", 0.1f, 0.2f, 0.3f, 1.0f);

        GLSMDraws.glEndList();
        GLSMDraws.glDeleteLists(listId, 1);
    }

    @Test
    void integerCurrentAttribRecordsAndReplaysFromAList() {
        final int index = 9;
        GLSMCurrentAttribs.glVertexAttribI4i(index, 0, 0, 0, 1);
        final int listId = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(listId, GL11.GL_COMPILE);
        GLSMCurrentAttribs.glVertexAttribI4i(index, 7, -8, 9, 10);
        GLSMDraws.glEndList();
        final IntBuffer cached = BufferUtils.createIntBuffer(4);
        GLSMQueries.glGetVertexAttribIiv(index, GL20.GL_CURRENT_VERTEX_ATTRIB, cached);
        assertEquals(0, cached.get(0), "GL_COMPILE records the integer attrib without applying it");
        GLSMDraws.glCallList(listId);
        GLSMQueries.glGetVertexAttribIiv(index, GL20.GL_CURRENT_VERTEX_ATTRIB, cached);
        final IntBuffer driver = BufferUtils.createIntBuffer(4);
        GL30.glGetVertexAttribI(index, GL20.GL_CURRENT_VERTEX_ATTRIB, driver);
        for (int i = 0; i < 4; i++) {
            assertEquals(new int[] {7, -8, 9, 10}[i], cached.get(i), "replayed integer attrib component " + i);
            assertEquals(cached.get(i), driver.get(i), "the driver holds the replayed integer attrib component " + i);
        }
        GLSMCurrentAttribs.glVertexAttribI4i(index, 0, 0, 0, 1);
        GLSMDraws.glDeleteLists(listId, 1);
    }
}
