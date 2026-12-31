package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;

public final class IssuedState {
    public static final int SRC_RGB = GLSMBlend.SRC_RGB;
    public static final int DST_RGB = GLSMBlend.DST_RGB;
    public static final int SRC_ALPHA = GLSMBlend.SRC_ALPHA;
    public static final int DST_ALPHA = GLSMBlend.DST_ALPHA;

    public static final int MASK_RED = GLSMBlend.MASK_RED;
    public static final int MASK_GREEN = GLSMBlend.MASK_GREEN;
    public static final int MASK_BLUE = GLSMBlend.MASK_BLUE;
    public static final int MASK_ALPHA = GLSMBlend.MASK_ALPHA;

    private IssuedState() {}

    public static boolean blendEnabled(GLContextState c, int buf) {
        return GLSMEnable.isIndexedEnabled(c, GL11.GL_BLEND, buf);
    }

    public static int blendFactor(GLContextState c, int buf, int field) {
        final int factor = GLSMBlend.bufferBlendFunc(c, buf, field);
        if (field == SRC_ALPHA) return GLSMBlend.emittedSrcAlpha(GLSMBlend.bufferBlendFunc(c, buf, DST_RGB), factor);
        if (field == DST_ALPHA) return GLSMBlend.emittedDstAlpha(GLSMBlend.bufferBlendFunc(c, buf, DST_RGB), factor);
        return factor;
    }

    public static int blendEquation(GLContextState c, int buf, boolean alpha) {
        return GLSMBlend.bufferBlendEquation(c, buf, alpha);
    }

    public static int colorMask(GLContextState c, int buf) {
        return GLSMBlend.bufferColorMask(c, buf);
    }

    public static float viewport(GLContextState c, int i, int field) {
        return GLSMRasterizer.viewportValue(c, i, field);
    }

    public static int scissor(GLContextState c, int i, int field) {
        return GLSMRasterizer.scissorValue(c, i, field);
    }

    public static boolean scissorEnabled(GLContextState c, int i) {
        return GLSMEnable.isIndexedEnabled(c, GL11.GL_SCISSOR_TEST, i);
    }

    public static double depthRange(GLContextState c, int i, boolean far) {
        return GLSMDepthStencilAlpha.depthRangeValue(c, i, far);
    }

    public static int provokingVertex(GLContextState c) {
        return GLSMDraws.issuedProvokingVertex(c);
    }

    public static int boundBuffer(GLContextState c, int target) {
        return GLSMBuffers.bufferForTarget(c, target);
    }

    public static int arrayFirst(GLContextState c) {
        return c.convertedDraws.arrayFirst;
    }

    public static int arrayCount(GLContextState c) {
        return c.convertedDraws.arrayCount;
    }
}
