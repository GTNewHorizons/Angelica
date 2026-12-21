package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;

public final class QuadConverter {
    private QuadConverter() {}

    public static void drawQuadsAsTriangles(GLContextState glCtx, int first, int vertexCount) {
        GLSMDraws.preDraw(glCtx, GL11.GL_TRIANGLES);
        ProvokingVertexEmulation.refreshIfRelinked(glCtx);
        ConvertedDraws.drawArrays(glCtx, GL11.GL_QUADS, first, vertexCount, 1, 0, false);
    }
}
