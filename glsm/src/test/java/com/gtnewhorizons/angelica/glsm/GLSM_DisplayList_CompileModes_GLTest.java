package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class GLSM_DisplayList_CompileModes_GLTest {

    private static final int COMPILE = GL11.GL_COMPILE;
    private static final int EXECUTE = GL11.GL_COMPILE_AND_EXECUTE;
    private static final int[] CAPS = {GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE};

    private int list;

    @BeforeEach
    void create() {
        list = GLSMDraws.glGenLists(1);
    }

    @AfterEach
    void delete() {
        DisplayListManager.abortCompilation();
        GLSMDraws.glDeleteLists(list, 1);
        for (int cap : CAPS) GLSMEnable.glDisable(cap);
        for (int mode : new int[] {GL11.GL_PROJECTION, GL11.GL_MODELVIEW}) {
            GLSMMatrices.glMatrixMode(mode);
            GLSMMatrices.glLoadIdentity();
        }
    }

    private static void enableAll() {
        for (int cap : CAPS) GLSMEnable.glEnable(cap);
    }

    private static void assertEnabled(boolean expected, String when) {
        for (int cap : CAPS) assertEquals(expected, GL11.glIsEnabled(cap), when + ", 0x" + Integer.toHexString(cap));
    }

    private static void translate(float x) {
        GLSMMatrices.glTranslatef(x, 0, 0);
    }

    private static void assertX(float expected, int matrix, String when) {
        final FloatBuffer out = BufferUtils.createFloatBuffer(16);
        GLSMQueries.glGetFloat(matrix, out);
        assertEquals(expected, out.get(12), 0.001f, when);
    }

    @ParameterizedTest
    @ValueSource(ints = {COMPILE, EXECUTE})
    void theDriverSeesAStateWhenItIsExecuted(int mode) {
        GLSMDraws.glNewList(list, mode);
        enableAll();
        assertEnabled(mode == EXECUTE, "in the list");
        GLSMDraws.glEndList();
        assertEnabled(mode == EXECUTE, "after the list");
        GLSMDraws.glCallList(list);
        assertEnabled(true, "called");
    }

    @ParameterizedTest
    @ValueSource(ints = {COMPILE, EXECUTE})
    void aTransformMovesTheMatrixWhenItIsExecuted(int mode) {
        final float moved = mode == EXECUTE ? 10 : 0;
        GLSMDraws.glNewList(list, mode);
        translate(10);
        // GL applies a transform at once, GLSM collects them.
        if (mode == EXECUTE) DisplayListManager.flushMatrix();
        assertX(moved, GL11.GL_MODELVIEW_MATRIX, "in the list");
        enableAll();
        assertX(moved, GL11.GL_MODELVIEW_MATRIX, "after a state");
        GLSMDraws.glEndList();
        assertX(moved, GL11.GL_MODELVIEW_MATRIX, "after the list");
    }

    @ParameterizedTest
    @ValueSource(ints = {COMPILE, EXECUTE})
    void aPopBringsThePushedMatrixBack(int mode) {
        translate(100);
        GLSMDraws.glNewList(list, mode);
        GLSMMatrices.glPushMatrix();
        translate(10);
        if (mode == EXECUTE) DisplayListManager.flushMatrix();
        assertX(mode == EXECUTE ? 110 : 100, GL11.GL_MODELVIEW_MATRIX, "pushed");
        GLSMMatrices.glPopMatrix();
        assertX(100, GL11.GL_MODELVIEW_MATRIX, "popped");
        GLSMDraws.glEndList();
        GLSMDraws.glCallList(list);
        assertX(100, GL11.GL_MODELVIEW_MATRIX, "called");
    }

    @Test
    void aListRemembersTheMatrixOfEachTransform() {
        GLSMDraws.glNewList(list, COMPILE);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        translate(5);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        translate(10);
        GLSMDraws.glEndList();
        assertX(0, GL11.GL_PROJECTION_MATRIX, "projection");
        assertX(0, GL11.GL_MODELVIEW_MATRIX, "modelview");
        GLSMDraws.glCallList(list);
        assertX(5, GL11.GL_PROJECTION_MATRIX, "projection, called");
        assertX(10, GL11.GL_MODELVIEW_MATRIX, "modelview, called");
    }
}
