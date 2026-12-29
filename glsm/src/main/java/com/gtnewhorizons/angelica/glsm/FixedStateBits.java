package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.states.PolygonState;
import org.lwjgl.opengl.GL11;

/** Depth, culling and the other fixed state a driver may build into a program, packed into an int. Parts without effect are left at 0. */
final class FixedStateBits {

    private static final int DEPTH_TEST = 1;
    private static final int DEPTH_WRITE = 1 << 1;
    private static final int DEPTH_FUNC_SHIFT = 2;
    private static final int CULL = 1 << 5;
    private static final int CULL_FACE_SHIFT = 6;
    private static final int CLOCKWISE = 1 << 10;
    private static final int POLYGON_MODE_SHIFT = 11;
    private static final int POLYGON_OFFSET = 1 << 13;
    private static final int STENCIL = 1 << 14;
    private static final int LOGIC_OP = 1 << 15;
    private static final int SRGB = 1 << 16;
    private static final int ALPHA_TO_COVERAGE = 1 << 17;
    private static final int CLIP_SHIFT = 18;
    private static final int CLIP_MASK = 0xFF;
    private static final int DEPTH_CLAMP = 1 << 26;

    private FixedStateBits() {}

    static int of(GLContextState glCtx) {
        int bits = glCtx.clipPlaneEnabledMask << CLIP_SHIFT;
        if (glCtx.depthTest.isEnabled()) {
            bits |= DEPTH_TEST | glCtx.depthState.getFunc() - GL11.GL_NEVER << DEPTH_FUNC_SHIFT;
            if (glCtx.depthState.isEnabled()) bits |= DEPTH_WRITE;
        }
        final PolygonState polygon = glCtx.polygonState;
        if (glCtx.cullState.isEnabled()) bits |= CULL | polygon.getCullFaceMode() - GL11.GL_FRONT << CULL_FACE_SHIFT;
        if (polygon.getFrontFace() == GL11.GL_CW) bits |= CLOCKWISE;
        bits |= GL11.GL_FILL - polygon.getFrontMode() << POLYGON_MODE_SHIFT;
        if (glCtx.polygonOffsetFillState.isEnabled()) bits |= POLYGON_OFFSET;
        if (glCtx.stencilTest.isEnabled()) bits |= STENCIL;
        if (glCtx.colorLogicOpState.isEnabled()) bits |= LOGIC_OP;
        if (glCtx.framebufferSrgbState.isEnabled()) bits |= SRGB;
        if (glCtx.sampleAlphaToCoverageState.isEnabled()) bits |= ALPHA_TO_COVERAGE;
        if (glCtx.depthClampState.isEnabled()) bits |= DEPTH_CLAMP;
        return bits;
    }

    static String text(int bits) {
        final StringBuilder text = new StringBuilder("depth ");
        if ((bits & DEPTH_TEST) == 0) {
            text.append("off");
        } else {
            text.append(GLDebug.getComparisonFuncName(GL11.GL_NEVER + (bits >> DEPTH_FUNC_SHIFT & 7)));
            if ((bits & DEPTH_WRITE) == 0) text.append(" read-only");
        }
        text.append(", cull ").append((bits & CULL) == 0 ? "off" : GLDebug.getCullFaceName(GL11.GL_FRONT + (bits >> CULL_FACE_SHIFT & 0xF)));
        if ((bits & CLOCKWISE) != 0) text.append(" clockwise");
        final int polygonMode = bits >> POLYGON_MODE_SHIFT & 3;
        if (polygonMode != 0) text.append(polygonMode == 1 ? ", polygon lines" : ", polygon points");
        if ((bits & POLYGON_OFFSET) != 0) text.append(", polygon offset");
        if ((bits & STENCIL) != 0) text.append(", stencil");
        if ((bits & LOGIC_OP) != 0) text.append(", logic op");
        if ((bits & SRGB) != 0) text.append(", sRGB");
        if ((bits & ALPHA_TO_COVERAGE) != 0) text.append(", alpha to coverage");
        final int clip = bits >>> CLIP_SHIFT & CLIP_MASK;
        if (clip != 0) text.append(", clip planes 0x").append(Integer.toHexString(clip));
        if ((bits & DEPTH_CLAMP) != 0) text.append(", depth clamp");
        return text.toString();
    }
}
