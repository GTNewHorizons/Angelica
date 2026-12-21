package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.util.GLSMUtil.verifyIsEnabled;
import static com.gtnewhorizons.angelica.util.GLSMUtil.verifyState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_PopAttribMaskFidelity_GLTest {

    private static final int COLOR_ATTRIB = VertexFormatElement.Usage.COLOR.getAttributeLocation();

    private static int scanClipPlaneMask() {
        final BooleanStateStack[] planes = GLSMRasterizer.getClipPlaneStates();
        int mask = 0;
        for (int i = 0; i < planes.length; i++) {
            if (planes[i].isEnabled()) mask |= (1 << i);
        }
        return mask;
    }

    private static void verifyClipPlaneMask(String message) {
        final int scanned = scanClipPlaneMask();
        assertEquals(scanned, GLStateManager.ctx().clipPlaneEnabledMask, message + " - mask mismatch");
        assertEquals(scanned != 0, GLSMRasterizer.anyClipPlaneEnabled(), message + " - anyClipPlaneEnabled mismatch");
    }

    @Test
    void colorBufferBitDoesNotRestoreCull() {
        try {
            verifyIsEnabled(GL11.GL_CULL_FACE, false, "Cull - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            GLSMAttribStack.glPopAttrib();

            verifyIsEnabled(GL11.GL_CULL_FACE, true, "Cull - Not a GL_COLOR_BUFFER_BIT member, must stay toggled");
        } finally {
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        }
    }

    @Test
    void innerNonMemberPopKeepsChange_OuterMemberPopRestores() {
        try {
            verifyIsEnabled(GL11.GL_CULL_FACE, false, "Cull - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            verifyIsEnabled(GL11.GL_CULL_FACE, true, "Cull - After enable inside inner bracket");

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_CULL_FACE, true, "Cull - Inner pop is not a member, must stay toggled");

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_CULL_FACE, false, "Cull - Outer pop is a member, must restore to pre-inner value");
        } finally {
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        }
    }

    @Test
    void modifyBeforeInnerPush_SurvivesInnerNonMemberPop() {
        try {
            verifyIsEnabled(GL11.GL_CULL_FACE, false, "Cull - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            verifyIsEnabled(GL11.GL_CULL_FACE, true, "Cull - After enable at outer depth");

            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_CULL_FACE, true, "Cull - Inner pop is not a member, must stay toggled");

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_CULL_FACE, false, "Cull - Outer pop is a member, must restore");
        } finally {
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        }
    }

    @Test
    void twoModifiesAtOneDepthRestoreOnce() {
        try {
            verifyIsEnabled(GL11.GL_BLEND, false, "Blend - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMEnable.glEnable(GL11.GL_BLEND);
            verifyIsEnabled(GL11.GL_BLEND, true, "Blend - After multiple toggles at one depth");

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_BLEND, false, "Blend - GL_COLOR_BUFFER_BIT member, must restore original");
        } finally {
            GLSMEnable.glDisable(GL11.GL_BLEND);
        }
    }

    @Test
    void lightingBitRestoresLightingAndLightEnables() {
        try {
            verifyIsEnabled(GL11.GL_LIGHTING, false, "Lighting - Initial");
            verifyIsEnabled(GL11.GL_LIGHT0, false, "Light0 - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_LIGHTING_BIT);
            GLSMEnable.glEnable(GL11.GL_LIGHTING);
            GLSMEnable.glEnable(GL11.GL_LIGHT0);
            verifyIsEnabled(GL11.GL_LIGHTING, true, "Lighting - After enable");
            verifyIsEnabled(GL11.GL_LIGHT0, true, "Light0 - After enable");

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(GL11.GL_LIGHTING, false, "Lighting - GL_LIGHTING_BIT member, must restore");
            verifyIsEnabled(GL11.GL_LIGHT0, false, "Light0 - GL_LIGHTING_BIT member, must restore");
        } finally {
            GLSMEnable.glDisable(GL11.GL_LIGHTING);
            GLSMEnable.glDisable(GL11.GL_LIGHT0);
        }
    }

    @Test
    void enableDisableTracksClipPlaneMask() {
        try {
            verifyClipPlaneMask("Initial");

            GLSMEnable.glEnable(GL11.GL_CLIP_PLANE0);
            verifyIsEnabled(GL11.GL_CLIP_PLANE0, true, "Clip0 - After enable");
            verifyClipPlaneMask("After enable");

            GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0);
            verifyIsEnabled(GL11.GL_CLIP_PLANE0, false, "Clip0 - After disable");
            verifyClipPlaneMask("After disable");
        } finally {
            GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0);
        }
    }

    static Stream<Arguments> clipPlanePops() {
        return Stream.of(
            Arguments.of("GL_TRANSFORM_BIT", GL11.GL_TRANSFORM_BIT, GL11.GL_CLIP_PLANE1, true),
            Arguments.of("GL_COLOR_BUFFER_BIT", GL11.GL_COLOR_BUFFER_BIT, GL11.GL_CLIP_PLANE2, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void clipPlanePops(String bitName, int bit, int plane, boolean member) {
        try {
            verifyClipPlaneMask("Initial");

            GLSMAttribStack.glPushAttrib(bit);
            GLSMEnable.glEnable(plane);
            verifyIsEnabled(plane, true, "After enable inside " + bitName);
            verifyClipPlaneMask("After enable inside " + bitName);

            GLSMAttribStack.glPopAttrib();
            verifyIsEnabled(plane, !member, member ? bitName + " member, must restore" : "Not a " + bitName + " member, must stay toggled");
            verifyClipPlaneMask("After " + bitName + " pop");
        } finally {
            GLSMEnable.glDisable(plane);
        }
    }

    @Test
    void scissorBoxFollowsScissorBitOnly() {
        final int[] boxA = { 10, 20, 100, 200 };
        final int[] boxB = { 30, 40, 50, 60 };
        try {
            GLSMRasterizer.glScissor(boxA[0], boxA[1], boxA[2], boxA[3]);
            GLSMRasterizer.disableScissorTest();
            verifyState(GL11.GL_SCISSOR_BOX, boxA, "Scissor box - Initial");
            verifyIsEnabled(GL11.GL_SCISSOR_TEST, false, "Scissor - Initial");

            GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(boxB[0], boxB[1], boxB[2], boxB[3]);
            GLSMAttribStack.glPopAttrib();

            verifyState(GL11.GL_SCISSOR_BOX, boxA, "Scissor box - GL_SCISSOR_BIT member, must restore");
            verifyIsEnabled(GL11.GL_SCISSOR_TEST, false, "Scissor - GL_SCISSOR_BIT member, must restore");

            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(boxB[0], boxB[1], boxB[2], boxB[3]);
            GLSMAttribStack.glPopAttrib();

            verifyState(GL11.GL_SCISSOR_BOX, boxB, "Scissor box - Not a GL_ENABLE_BIT member, must stay changed");
            verifyIsEnabled(GL11.GL_SCISSOR_TEST, false, "Scissor - GL_ENABLE_BIT member, must restore");
        } finally {
            GLSMRasterizer.disableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 800, 600);
        }
    }

    @Test
    void rasterizerDiscardIsNotAnEnableBitMember() {
        try {
            verifyIsEnabled(GL30.GL_RASTERIZER_DISCARD, false, "RasterizerDiscard - Initial");

            GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
            verifyIsEnabled(GL30.GL_RASTERIZER_DISCARD, true, "RasterizerDiscard - After enable");

            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            verifyIsEnabled(GL30.GL_RASTERIZER_DISCARD, false, "RasterizerDiscard - After disable inside GL_ENABLE_BIT");
            GLSMAttribStack.glPopAttrib();

            verifyIsEnabled(GL30.GL_RASTERIZER_DISCARD, false, "RasterizerDiscard - Not a GL_ENABLE_BIT member, must stay disabled");
        } finally {
            GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
        }
    }

    private static final int CLIENT_VERTEX_ARRAYS = -1;
    private static final IntBuffer glInts = BufferUtils.createIntBuffer(16);
    private static final IntBuffer glsmInts = BufferUtils.createIntBuffer(16);
    private static final FloatBuffer glFloats = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer glsmFloats = BufferUtils.createFloatBuffer(16);
    private static final DoubleBuffer glDoubles = BufferUtils.createDoubleBuffer(16);
    private static final DoubleBuffer glsmDoubles = BufferUtils.createDoubleBuffer(16);
    private static final ByteBuffer glBytes = BufferUtils.createByteBuffer(16);
    private static final ByteBuffer glsmBytes = BufferUtils.createByteBuffer(16);
    private static int framebuffer;

    private static void assertIndexedEnabled(int cap, int index, boolean expected) {
        assertEquals(expected, GL30.glIsEnabledi(cap, index), "GL indexed enable 0x" + Integer.toHexString(cap) + "[" + index + "]");
        assertEquals(expected, GLSMEnable.glIsEnabledi(cap, index), "GLSM indexed enable 0x" + Integer.toHexString(cap) + "[" + index + "]");
    }

    private static void assertCurrentAttrib(int index, float... expected) {
        final FloatBuffer driver = BufferUtils.createFloatBuffer(4);
        GL20.glGetVertexAttrib(index, GL20.GL_CURRENT_VERTEX_ATTRIB, driver);
        final FloatBuffer cached = BufferUtils.createFloatBuffer(4);
        GLSMQueries.glGetVertexAttribfv(index, GL20.GL_CURRENT_VERTEX_ATTRIB, cached);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], driver.get(i), "driver current attrib " + index + "[" + i + "] restored");
            assertEquals(expected[i], cached.get(i), "GLSM current attrib " + index + "[" + i + "] restored");
        }
    }

    private static void flushFfpColorOverGenericAttrib() {
        GLSMCurrentAttribs.glVertexAttrib4f(7, 1.0f, 2.0f, 3.0f, 4.0f);
        GLSMCurrentAttribs.glColor4f(0.5f, 0.25f, 0.75f, 1.0f);
        flushFfpCurrent();
    }

    private static void flushFfpCurrent() {
        final int program = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
        GLSMPrograms.glUseProgram(program);
        GLSMCurrentAttribs.flushDeferredVertexAttribs(GLStateManager.ctx(), false, true, true, true);
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(program);
    }

    private static void setFfpColor() {
        GLSMCurrentAttribs.glVertexAttrib4f(COLOR_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f);
        GLSMCurrentAttribs.glColor4f(0.5f, 0.25f, 0.75f, 1.0f);
        flushFfpCurrent();
    }

    private static void assertFfpColorReissued() {
        flushFfpCurrent();
        final FloatBuffer driver = BufferUtils.createFloatBuffer(4);
        GL20.glGetVertexAttrib(COLOR_ATTRIB, GL20.GL_CURRENT_VERTEX_ATTRIB, driver);
        final float[] expected = {0.5f, 0.25f, 0.75f, 1.0f};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], driver.get(i), "driver color attrib[" + i + "] holds the FFP color after the next flush");
    }

    private static void resetFfpColor() {
        GLSMCurrentAttribs.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
        GLSMCurrentAttribs.glVertexAttrib4f(COLOR_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f);
    }

    private static void assertIndexedInts(int pname, int index, int... expected) {
        GL30.glGetInteger(pname, index, (IntBuffer) glInts.clear());
        GLSMQueries.glGetIntegeri_v(pname, index, (IntBuffer) glsmInts.clear());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], glInts.get(i), "GL 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
            assertEquals(expected[i], glsmInts.get(i), "GLSM 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
        }
    }

    private static void assertIndexedFloats(int pname, int index, float... expected) {
        GL41.glGetFloat(pname, index, (FloatBuffer) glFloats.clear());
        GLSMQueries.glGetFloati_v(pname, index, (FloatBuffer) glsmFloats.clear());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], glFloats.get(i), 0.0f, "GL 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
            assertEquals(expected[i], glsmFloats.get(i), 0.0f, "GLSM 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
        }
    }

    private static void assertIndexedDoubles(int pname, int index, double... expected) {
        GL41.glGetDouble(pname, index, (DoubleBuffer) glDoubles.clear());
        GLSMQueries.glGetDoublei_v(pname, index, (DoubleBuffer) glsmDoubles.clear());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], glDoubles.get(i), 0.0, "GL 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
            assertEquals(expected[i], glsmDoubles.get(i), 0.0, "GLSM 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
        }
    }

    private static void assertIndexedBooleans(int pname, int index, boolean... expected) {
        GL30.glGetBoolean(pname, index, (ByteBuffer) glBytes.clear());
        GLSMQueries.glGetBooleani_v(pname, index, (ByteBuffer) glsmBytes.clear());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i] ? GL11.GL_TRUE : GL11.GL_FALSE, glBytes.get(i), "GL 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
            assertEquals(expected[i] ? GL11.GL_TRUE : GL11.GL_FALSE, glsmBytes.get(i), "GLSM 0x" + Integer.toHexString(pname) + "[" + index + "] component " + i);
        }
    }

    private static void bindScratchFramebuffer() {
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
    }

    private static void deleteScratchFramebuffer() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
    }

    private static Arguments row(String name, BooleanSupplier supported, int bit, Runnable baseline, Runnable change, Runnable verify, Runnable cleanup) {
        return Arguments.of(name, supported, bit, baseline, change, verify, cleanup);
    }

    private static boolean gl40() {
        return GLStateManager.capabilities.OpenGL40;
    }

    private static boolean gl41() {
        return GLStateManager.capabilities.OpenGL41;
    }

    static Stream<Arguments> newStatePops() {
        final BooleanSupplier core = () -> true;
        final Runnable noBlend = () -> GLSMEnable.glDisable(GL11.GL_BLEND);
        final Runnable defaultBlendFunc = () -> GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        final Runnable defaultEquation = () -> GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        final Runnable fullMask = () -> GLSMBlend.glColorMask(true, true, true, true);
        final Runnable defaultViewport = () -> GLSMRasterizer.glViewport(0, 0, 800, 600);
        final Runnable defaultDepthRange = () -> GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
        final Runnable defaultScissor = () -> GLSMRasterizer.glScissor(0, 0, 800, 600);
        final Runnable noScissor = () -> GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
        final Runnable defaultClip = () -> GLSMRasterizer.glClipControl(GL20.GL_LOWER_LEFT, GL45.GL_NEGATIVE_ONE_TO_ONE);
        final Runnable defaultCoverage = () -> GLSMRasterizer.glSampleCoverage(1.0f, false);
        final Runnable defaultClamp = () -> GLSMBlend.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL30.GL_FIXED_ONLY);
        final Runnable noRestart = () -> {
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glPrimitiveRestartIndex(0);
        };
        return Stream.of(
            row("blend enable[1] GL_COLOR_BUFFER_BIT", core, GL11.GL_COLOR_BUFFER_BIT, noBlend, () -> GLSMEnable.glEnablei(GL11.GL_BLEND, 1), () -> assertIndexedEnabled(GL11.GL_BLEND, 1, false), noBlend),
            row("blend enable[1] GL_ENABLE_BIT", core, GL11.GL_ENABLE_BIT, noBlend, () -> GLSMEnable.glEnablei(GL11.GL_BLEND, 1), () -> assertIndexedEnabled(GL11.GL_BLEND, 1, false), noBlend),
            row("blend enable[0] GL_ENABLE_BIT", core, GL11.GL_ENABLE_BIT, noBlend, () -> GLSMEnable.glEnablei(GL11.GL_BLEND, 0), () -> assertIndexedEnabled(GL11.GL_BLEND, 0, false), noBlend),
            row("blend func[1] GL_COLOR_BUFFER_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl40, GL11.GL_COLOR_BUFFER_BIT, defaultBlendFunc,
                () -> GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE),
                () -> {
                    assertIndexedInts(GL14.GL_BLEND_SRC_RGB, 1, GL11.GL_SRC_ALPHA);
                    assertIndexedInts(GL14.GL_BLEND_DST_ALPHA, 1, GL11.GL_ONE_MINUS_SRC_ALPHA);
                }, defaultBlendFunc),
            row("blend equation[1] GL_COLOR_BUFFER_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl40, GL11.GL_COLOR_BUFFER_BIT, defaultEquation,
                () -> GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_MAX, GL14.GL_MIN), () -> assertIndexedInts(GL20.GL_BLEND_EQUATION_ALPHA, 1, GL14.GL_FUNC_ADD), defaultEquation),
            row("color mask[1] GL_COLOR_BUFFER_BIT", core, GL11.GL_COLOR_BUFFER_BIT, fullMask, () -> GLSMBlend.glColorMaski(1, false, true, false, true),
                () -> assertIndexedBooleans(GL11.GL_COLOR_WRITEMASK, 1, true, true, true, true), fullMask),
            row("viewport[1] GL_VIEWPORT_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl41, GL11.GL_VIEWPORT_BIT, defaultViewport, () -> GLSMRasterizer.glViewportIndexedf(1, 4.0f, 8.0f, 16.0f, 32.0f),
                () -> assertIndexedFloats(GL11.GL_VIEWPORT, 1, 0.0f, 0.0f, 800.0f, 600.0f), defaultViewport),
            row("depth range[1] GL_VIEWPORT_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl41, GL11.GL_VIEWPORT_BIT, defaultDepthRange, () -> GLSMDepthStencilAlpha.glDepthRangeIndexed(1, 0.25, 0.75),
                () -> assertIndexedDoubles(GL11.GL_DEPTH_RANGE, 1, 0.0, 1.0), defaultDepthRange),
            row("scissor box[1] GL_SCISSOR_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl41, GL11.GL_SCISSOR_BIT, defaultScissor, () -> GLSMRasterizer.glScissorIndexed(1, 1, 2, 3, 4),
                () -> assertIndexedInts(GL11.GL_SCISSOR_BOX, 1, 0, 0, 800, 600), defaultScissor),
            row("scissor enable[1] GL_SCISSOR_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl41, GL11.GL_SCISSOR_BIT, noScissor, () -> GLSMEnable.glEnablei(GL11.GL_SCISSOR_TEST, 1),
                () -> assertIndexedEnabled(GL11.GL_SCISSOR_TEST, 1, false), noScissor),
            row("scissor enable[1] GL_ENABLE_BIT", GLSM_PopAttribMaskFidelity_GLTest::gl41, GL11.GL_ENABLE_BIT, noScissor, () -> GLSMEnable.glEnablei(GL11.GL_SCISSOR_TEST, 1),
                () -> assertIndexedEnabled(GL11.GL_SCISSOR_TEST, 1, false), noScissor),
            row("clip control GL_TRANSFORM_BIT", () -> GLStateManager.capabilities.OpenGL45, GL11.GL_TRANSFORM_BIT, defaultClip, () -> GLSMRasterizer.glClipControl(GL20.GL_UPPER_LEFT, GL45.GL_ZERO_TO_ONE),
                () -> {
                    verifyState(GL45.GL_CLIP_ORIGIN, GL20.GL_LOWER_LEFT, "Clip origin restored");
                    verifyState(GL45.GL_CLIP_DEPTH_MODE, GL45.GL_NEGATIVE_ONE_TO_ONE, "Clip depth mode restored");
                }, defaultClip),
            row("depth clamp GL_TRANSFORM_BIT", core, GL11.GL_TRANSFORM_BIT, () -> GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP), () -> GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP),
                () -> verifyIsEnabled(GL32.GL_DEPTH_CLAMP, false, "Depth clamp restored"), () -> GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP)),
            row("depth clamp GL_ENABLE_BIT", core, GL11.GL_ENABLE_BIT, () -> GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP), () -> GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP),
                () -> verifyIsEnabled(GL32.GL_DEPTH_CLAMP, false, "Depth clamp restored"), () -> GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP)),
            row("framebuffer sRGB GL_COLOR_BUFFER_BIT", core, GL11.GL_COLOR_BUFFER_BIT, () -> GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB), () -> GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB),
                () -> verifyIsEnabled(GL30.GL_FRAMEBUFFER_SRGB, false, "sRGB restored"), () -> GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB)),
            row("framebuffer sRGB GL_ENABLE_BIT", core, GL11.GL_ENABLE_BIT, () -> GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB), () -> GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB),
                () -> verifyIsEnabled(GL30.GL_FRAMEBUFFER_SRGB, false, "sRGB restored"), () -> GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB)),
            row("generic current attrib GL_CURRENT_BIT", core, GL11.GL_CURRENT_BIT, () -> GLSMCurrentAttribs.glVertexAttrib4f(7, 0.0f, 0.0f, 0.0f, 1.0f), () -> GLSMCurrentAttribs.glVertexAttrib4f(7, 1.0f, 2.0f, 3.0f, 4.0f),
                () -> assertCurrentAttrib(7, 0.0f, 0.0f, 0.0f, 1.0f), () -> GLSMCurrentAttribs.glVertexAttrib4f(7, 0.0f, 0.0f, 0.0f, 1.0f)),
            row("generic current attrib after an FFP write GL_CURRENT_BIT", core, GL11.GL_CURRENT_BIT, () -> GLSMCurrentAttribs.glVertexAttrib4f(COLOR_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f),
                GLSM_PopAttribMaskFidelity_GLTest::flushFfpColorOverGenericAttrib, () -> assertCurrentAttrib(COLOR_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f),
                () -> GLSMCurrentAttribs.glVertexAttrib4f(COLOR_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f)),
            row("FFP color after a generic pop GL_CURRENT_BIT", core, GL11.GL_CURRENT_BIT, GLSM_PopAttribMaskFidelity_GLTest::setFfpColor,
                () -> GLSMCurrentAttribs.glVertexAttrib4f(COLOR_ATTRIB, 1.0f, 2.0f, 3.0f, 4.0f), GLSM_PopAttribMaskFidelity_GLTest::assertFfpColorReissued,
                GLSM_PopAttribMaskFidelity_GLTest::resetFfpColor),
            row("program point size GL_ENABLE_BIT", core, GL11.GL_ENABLE_BIT, () -> GLSMEnable.glDisable(GL32.GL_PROGRAM_POINT_SIZE), () -> GLSMEnable.glEnable(GL32.GL_PROGRAM_POINT_SIZE),
                () -> verifyIsEnabled(GL32.GL_PROGRAM_POINT_SIZE, false, "Program point size restored"), () -> GLSMEnable.glDisable(GL32.GL_PROGRAM_POINT_SIZE)),
            row("sample coverage GL_MULTISAMPLE_BIT", core, GL13.GL_MULTISAMPLE_BIT, defaultCoverage, () -> GLSMRasterizer.glSampleCoverage(0.5f, true),
                () -> {
                    verifyState(GL13.GL_SAMPLE_COVERAGE_VALUE, 1.0f, "Coverage value restored");
                    verifyState(GL13.GL_SAMPLE_COVERAGE_INVERT, false, "Coverage invert restored");
                }, defaultCoverage),
            row("clamp read color GL_COLOR_BUFFER_BIT", core, GL11.GL_COLOR_BUFFER_BIT, defaultClamp, () -> GLSMBlend.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL11.GL_FALSE),
                () -> verifyState(GL30.GL_CLAMP_READ_COLOR, GL30.GL_FIXED_ONLY, "Clamp read color restored"), defaultClamp),
            row("read buffer GL_PIXEL_MODE_BIT", core, GL11.GL_PIXEL_MODE_BIT, () -> {
                    bindScratchFramebuffer();
                    GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                }, () -> GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT1),
                () -> verifyState(GL11.GL_READ_BUFFER, GL30.GL_COLOR_ATTACHMENT0, "Read buffer restored"), GLSM_PopAttribMaskFidelity_GLTest::deleteScratchFramebuffer),
            row("draw buffers GL_COLOR_BUFFER_BIT", core, GL11.GL_COLOR_BUFFER_BIT, () -> {
                    bindScratchFramebuffer();
                    GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                }, () -> GLSMFramebuffer.glDrawBuffers(new int[] { GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2 }),
                () -> {
                    verifyState(GL20.GL_DRAW_BUFFER0, GL30.GL_COLOR_ATTACHMENT0, "Draw buffer 0 restored");
                    verifyState(GL20.GL_DRAW_BUFFER1, GL11.GL_NONE, "Draw buffer 1 restored");
                }, GLSM_PopAttribMaskFidelity_GLTest::deleteScratchFramebuffer),
            row("draw buffers of another framebuffer stay with it", core, GL11.GL_COLOR_BUFFER_BIT, () -> GLSMFramebuffer.glDrawBuffer(GLSMFramebuffer.DEFAULT_DRAW_BUFFER), () -> {
                    bindScratchFramebuffer();
                    GLSMFramebuffer.glDrawBuffers(new int[] { GL30.GL_COLOR_ATTACHMENT1 });
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                }, () -> {
                    verifyState(GL20.GL_DRAW_BUFFER0, GLSMFramebuffer.DEFAULT_DRAW_BUFFER, "Default framebuffer keeps its pushed draw buffer");
                    assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "Restoring the pushed draw buffer must not raise an error");
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                    verifyState(GL20.GL_DRAW_BUFFER0, GL30.GL_COLOR_ATTACHMENT1, "The other framebuffer keeps its own draw buffer");
                }, GLSM_PopAttribMaskFidelity_GLTest::deleteScratchFramebuffer),
            row("primitive restart client vertex array bit", core, CLIENT_VERTEX_ARRAYS, noRestart, () -> {
                    GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
                    GLSMDraws.glPrimitiveRestartIndex(0xFFFF);
                }, () -> {
                    verifyIsEnabled(GL31.GL_PRIMITIVE_RESTART, false, "Primitive restart restored");
                    verifyState(GL31.GL_PRIMITIVE_RESTART_INDEX, 0, "Restart index restored");
                }, noRestart),
            row("provoking vertex is not attrib state", core, GL11.GL_ALL_ATTRIB_BITS, () -> GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION),
                () -> GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION),
                () -> verifyState(GL32.GL_PROVOKING_VERTEX, GL32.GL_FIRST_VERTEX_CONVENTION, "Provoking vertex stays"), () -> GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION)),
            row("sample mask is not attrib state", core, GL11.GL_ALL_ATTRIB_BITS, () -> GLSMRasterizer.glSampleMaski(0, 0xFFFFFFFF), () -> GLSMRasterizer.glSampleMaski(0, 0x5),
                () -> assertIndexedInts(GL32.GL_SAMPLE_MASK_VALUE, 0, 0x5), () -> GLSMRasterizer.glSampleMaski(0, 0xFFFFFFFF)),
            row("seamless cube map is not attrib state", core, GL11.GL_ALL_ATTRIB_BITS, () -> GLSMEnable.glDisable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS),
                () -> GLSMEnable.glEnable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS),
                () -> verifyIsEnabled(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS, true, "Seamless stays"), () -> GLSMEnable.glDisable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS)),
            row("min sample shading is not attrib state", GLSM_PopAttribMaskFidelity_GLTest::gl40, GL11.GL_ALL_ATTRIB_BITS, () -> GLSMRasterizer.glMinSampleShading(0.0f),
                () -> GLSMRasterizer.glMinSampleShading(0.5f),
                () -> verifyState(GL40.GL_MIN_SAMPLE_SHADING_VALUE, 0.5f, "Min sample shading stays"), () -> GLSMRasterizer.glMinSampleShading(0.0f))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void newStatePops(String name, BooleanSupplier supported, int bit, Runnable baseline, Runnable change, Runnable verify, Runnable cleanup) {
        assumeTrue(supported.getAsBoolean(), name + " needs a newer GL context");
        baseline.run();
        try {
            if (bit == CLIENT_VERTEX_ARRAYS) {
                GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
                change.run();
                GLSMAttribStack.glPopClientAttrib();
            } else {
                GLSMAttribStack.glPushAttrib(bit);
                change.run();
                GLSMAttribStack.glPopAttrib();
            }
            verify.run();
        } finally {
            cleanup.run();
        }
    }

    @Test
    void stateSetPopReissuesSplitBufferEquations() {
        assumeTrue(gl40(), "per-buffer blend equations need GL 4.0");
        try {
            GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_MIN, GL14.GL_MIN);
            final int depth = GLSMAttribStack.pushState(StateSet.BLEND);
            GLSMBlend.glBlendEquationSeparatei(0, GL14.GL_MAX, GL14.GL_MAX);
            GLSMAttribStack.popStateTo(depth);
            assertIndexedInts(GL20.GL_BLEND_EQUATION_ALPHA, 1, GL14.GL_MIN);
            assertIndexedInts(GL20.GL_BLEND_EQUATION_ALPHA, 0, GL14.GL_FUNC_ADD);
        } finally {
            GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        }
    }

    @Test
    void clearDepthIsClamped() {
        try {
            GLSMDepthStencilAlpha.glClearDepth(2.0);
            verifyState(GL11.GL_DEPTH_CLEAR_VALUE, 1.0f, "Depth clear value - glClearDepth(2.0) must clamp to 1.0");
        } finally {
            GLSMDepthStencilAlpha.glClearDepth(1.0);
        }
    }
}
