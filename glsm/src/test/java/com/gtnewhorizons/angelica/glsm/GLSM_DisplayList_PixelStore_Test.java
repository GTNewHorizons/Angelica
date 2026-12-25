package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
public class GLSM_DisplayList_PixelStore_Test {

    @AfterEach
    void resetUnpackState() {
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        setUnpack(0, 0, 0);
    }

    private static void setUnpack(int rowLength, int skipRows, int skipPixels) {
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, rowLength);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, skipRows);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, skipPixels);
    }

    @Test
    void pixelStoreExecutesImmediatelyAndIsNotRecorded() {
        final int list = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 7);
        assertEquals(7, GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH), "must execute immediately during recording");
        GLSMDraws.glEndList();
        assertEquals(7, GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH), "must persist after glEndList");

        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GLSMDraws.glCallList(list);
        assertEquals(0, GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH), "must not have been recorded into the list");

        GLSMDraws.glDeleteLists(list, 1);
    }
}
