package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_StateQueryParity_GLTest {

    private static final IntBuffer INTS = BufferUtils.createIntBuffer(4);
    private static final FloatBuffer FLOATS = BufferUtils.createFloatBuffer(4);
    private static final DoubleBuffer DOUBLES = BufferUtils.createDoubleBuffer(4);
    private static final ByteBuffer BYTES = BufferUtils.createByteBuffer(4);
    private static final LongBuffer LONGS = BufferUtils.createLongBuffer(4);

    private static final int UBO_SLOT = 2;
    private static final long BUFFER_BYTES = 1024L;
    private static final int ALL_BITS = -1;

    private static final int SEPARATE_ATTRIB = 3;
    private static final int SEPARATE_BINDING = 5;
    private static final int CURRENT_ATTRIB = 7;

    private static int scratchBuffer;
    private static int scratchVao;
    private static int scratchFramebuffer;
    private static int scratchRenderbuffer;
    private static final int[] SCRATCH_ATTACHMENT_RENDERBUFFERS = new int[2];
    private static final float[] SAVED_VIEWPORT = new float[4];
    private static final int[] SAVED_SCISSOR = new int[4];
    private static final double[] SAVED_RANGE = new double[2];

    private enum Form {
        INT {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetInteger(pname));
            }

            @Override String driver(int pname, int index) {
                return String.valueOf(GL11.glGetInteger(pname));
            }
        },
        FLOAT {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetFloat(pname));
            }

            @Override String driver(int pname, int index) {
                return String.valueOf(GL11.glGetFloat(pname));
            }
        },
        BOOL {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetBoolean(pname));
            }

            @Override String driver(int pname, int index) {
                return String.valueOf(GL11.glGetBoolean(pname));
            }
        },
        INT4 {
            @Override String glsm(int pname, int index) {
                final int[] out = new int[4];
                GLSMQueries.glGetInteger(pname, out);
                return Arrays.toString(out);
            }

            @Override String driver(int pname, int index) {
                // LWJGL 2 asks for room for a matrix.
                final IntBuffer out = BufferUtils.createIntBuffer(16);
                GL11.glGetInteger(pname, out);
                return ints(out);
            }
        },
        INT_INDEXED {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetIntegeri(pname, index));
            }

            @Override String driver(int pname, int index) {
                return String.valueOf(GL30.glGetInteger(pname, index));
            }
        },
        INT64_INDEXED {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetInteger64i(pname, index));
            }

            @Override String driver(int pname, int index) {
                GL32.glGetInteger64(pname, index, (LongBuffer) LONGS.clear());
                return String.valueOf(LONGS.get(0));
            }
        },
        BOOL_INDEXED {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetBooleani(pname, index));
            }

            @Override String driver(int pname, int index) {
                GL30.glGetBoolean(pname, index, (ByteBuffer) BYTES.clear());
                return String.valueOf(BYTES.get(0) != GL11.GL_FALSE);
            }
        },
        BOOL4_INDEXED {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetBooleani_v(pname, index, (ByteBuffer) BYTES.clear());
                return bytes(BYTES);
            }

            @Override String driver(int pname, int index) {
                GL30.glGetBoolean(pname, index, (ByteBuffer) BYTES.clear());
                return bytes(BYTES);
            }
        },
        INT4_INDEXED {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetIntegeri_v(pname, index, (IntBuffer) INTS.clear());
                return ints(INTS);
            }

            @Override String driver(int pname, int index) {
                GL30.glGetInteger(pname, index, (IntBuffer) INTS.clear());
                return ints(INTS);
            }
        },
        FLOAT4_INDEXED {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetFloati_v(pname, index, (FloatBuffer) FLOATS.clear());
                return floats(FLOATS, 4);
            }

            @Override String driver(int pname, int index) {
                GL41.glGetFloat(pname, index, (FloatBuffer) FLOATS.clear());
                return floats(FLOATS, 4);
            }
        },
        VERTEX_ATTRIB {
            @Override String glsm(int pname, int index) {
                return String.valueOf(GLSMQueries.glGetVertexAttribi(index, pname));
            }

            @Override String driver(int pname, int index) {
                GL20.glGetVertexAttrib(index, pname, (IntBuffer) INTS.clear());
                return String.valueOf(INTS.get(0));
            }
        },
        VERTEX_ATTRIB_FLOAT4 {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetVertexAttribfv(index, pname, (FloatBuffer) FLOATS.clear());
                return floats(FLOATS, 4);
            }

            @Override String driver(int pname, int index) {
                GL20.glGetVertexAttrib(index, pname, (FloatBuffer) FLOATS.clear());
                return floats(FLOATS, 4);
            }
        },
        VERTEX_ATTRIB_INT4 {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetVertexAttribiv(index, pname, (IntBuffer) INTS.clear());
                return ints(INTS);
            }

            @Override String driver(int pname, int index) {
                GL20.glGetVertexAttrib(index, pname, (IntBuffer) INTS.clear());
                return ints(INTS);
            }
        },
        VERTEX_ATTRIB_IINT4 {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetVertexAttribIiv(index, pname, (IntBuffer) INTS.clear());
                return ints(INTS);
            }

            @Override String driver(int pname, int index) {
                GL30.glGetVertexAttribI(index, pname, (IntBuffer) INTS.clear());
                return ints(INTS);
            }
        },
        DOUBLE2_INDEXED {
            @Override String glsm(int pname, int index) {
                GLSMQueries.glGetDoublei_v(pname, index, (DoubleBuffer) DOUBLES.clear());
                return doubles(DOUBLES);
            }

            @Override String driver(int pname, int index) {
                GL41.glGetDouble(pname, index, (DoubleBuffer) DOUBLES.clear());
                return doubles(DOUBLES);
            }
        };

        abstract String glsm(int pname, int index);

        abstract String driver(int pname, int index);
    }

    private record Row(String label, int minVersion, Runnable set, Runnable restore, int pname, Form form, int index) {
        @Override
        public String toString() {
            return label;
        }
    }

    private static String bytes(ByteBuffer b) {
        return "[" + (b.get(0) != 0) + ", " + (b.get(1) != 0) + ", " + (b.get(2) != 0) + ", " + (b.get(3) != 0) + "]";
    }

    private static String ints(IntBuffer b) {
        return Arrays.toString(new int[] {b.get(0), b.get(1), b.get(2), b.get(3)});
    }

    private static String floats(FloatBuffer b, int count) {
        final float[] v = new float[count];
        for (int i = 0; i < count; i++) v[i] = b.get(i);
        return Arrays.toString(v);
    }

    private static String doubles(DoubleBuffer b) {
        return Arrays.toString(new double[] {b.get(0), b.get(1)});
    }

    private static int glVersion() {
        return GL11.glGetInteger(GL30.GL_MAJOR_VERSION) * 10 + GL11.glGetInteger(GL30.GL_MINOR_VERSION);
    }

    private static Row row(String label, int minVersion, Runnable set, Runnable restore, int pname, Form form) {
        return new Row(label, minVersion, set, restore, pname, form, 0);
    }

    private static Row indexed(String label, int minVersion, Runnable set, Runnable restore, int pname, Form form, int index) {
        return new Row(label, minVersion, set, restore, pname, form, index);
    }

    private static Row pixelStore(String label, int pname, int value, int fallback) {
        return new Row(label, 10, () -> GLSMTextures.glPixelStorei(pname, value), () -> GLSMTextures.glPixelStorei(pname, fallback), pname, Form.INT, 0);
    }

    private static Row faces(String label, int pname, int mode, int fallback, IntConsumer setter, Form form) {
        return row(label, 11, () -> setter.accept(mode), () -> setter.accept(fallback), pname, form);
    }

    private static Row toggled(String label, int minVersion, int cap) {
        return row(label, minVersion, () -> toggle(cap), () -> toggle(cap), cap, Form.BOOL);
    }

    private static void toggle(int cap) {
        if (GLSMQueries.glGetBoolean(cap)) GLSMEnable.glDisable(cap);
        else GLSMEnable.glEnable(cap);
    }

    private static Row savedBuffer(String label, int minVersion, int pname, int mode, IntConsumer setter) {
        final int[] saved = new int[1];
        return row(label, minVersion, () -> {
            saved[0] = GLSMQueries.glGetInteger(pname);
            setter.accept(mode);
        }, () -> setter.accept(saved[0]), pname, Form.INT);
    }

    private static void bindScratchBuffer(int target) {
        scratchBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(target, scratchBuffer);
        GLSMBuffers.glBufferData(target, BUFFER_BYTES, GL15.GL_STATIC_DRAW);
    }

    private static void releaseScratchBuffer(int target) {
        GLSMBuffers.glBindBuffer(target, 0);
        GLSMBuffers.glDeleteBuffers(scratchBuffer);
    }

    private static Row boundBuffer(String label, int minVersion, int target, int pname) {
        return row(label, minVersion, () -> bindScratchBuffer(target), () -> releaseScratchBuffer(target), pname, Form.INT);
    }

    private static void bindUniformRange() {
        final int alignment = GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT);
        scratchBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, scratchBuffer);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, 2L * alignment, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, UBO_SLOT, scratchBuffer, alignment, alignment);
    }

    private static void releaseUniformRange() {
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UBO_SLOT, 0);
        releaseScratchBuffer(GL31.GL_UNIFORM_BUFFER);
    }

    private static Row uniformRange(String label, int pname, Form form, int index) {
        return indexed(label, 31, GLSM_StateQueryParity_GLTest::bindUniformRange, GLSM_StateQueryParity_GLTest::releaseUniformRange, pname, form, index);
    }

    private static void bindRenderbuffer() {
        scratchRenderbuffer = GLSMFramebuffer.glGenRenderbuffers();
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, scratchRenderbuffer);
    }

    private static void releaseRenderbuffer() {
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        GLSMFramebuffer.glDeleteRenderbuffers(scratchRenderbuffer);
    }

    private static void bindTwoAttachmentFramebuffer() {
        scratchFramebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratchFramebuffer);
        for (int i = 0; i < SCRATCH_ATTACHMENT_RENDERBUFFERS.length; i++) {
            SCRATCH_ATTACHMENT_RENDERBUFFERS[i] = GLSMFramebuffer.glGenRenderbuffers();
            GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, SCRATCH_ATTACHMENT_RENDERBUFFERS[i]);
            GLSMFramebuffer.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, 4, 4);
            GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + i, GL30.GL_RENDERBUFFER, SCRATCH_ATTACHMENT_RENDERBUFFERS[i]);
        }
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        GLSMFramebuffer.glDrawBuffers(new int[] {GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT0});
        GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT1);
    }

    private static void releaseTwoAttachmentFramebuffer() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(scratchFramebuffer);
        for (int renderbuffer : SCRATCH_ATTACHMENT_RENDERBUFFERS) GLSMFramebuffer.glDeleteRenderbuffers(renderbuffer);
    }

    private static Row framebuffer(String label, int pname) {
        return row(label, 30, GLSM_StateQueryParity_GLTest::bindTwoAttachmentFramebuffer, GLSM_StateQueryParity_GLTest::releaseTwoAttachmentFramebuffer, pname, Form.INT);
    }

    private static void bindSeparateFormatVao() {
        scratchVao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(scratchVao);
        bindScratchBuffer(GL15.GL_ARRAY_BUFFER);
        GLSMVertexInput.glBindVertexBuffer(SEPARATE_BINDING, scratchBuffer, 48L, 24);
        GLSMVertexInput.glVertexAttribFormat(SEPARATE_ATTRIB, 3, GL11.GL_UNSIGNED_BYTE, true, 8);
        GLSMVertexInput.glVertexAttribBinding(SEPARATE_ATTRIB, SEPARATE_BINDING);
        GLSMVertexInput.glVertexBindingDivisor(SEPARATE_BINDING, 2);
    }

    private static void bindIntegerFormatVao() {
        bindSeparateFormatVao();
        GLSMVertexInput.glVertexAttribIFormat(SEPARATE_ATTRIB, 2, GL11.GL_SHORT, 4);
    }

    private static void repointSeparateAttrib() {
        bindSeparateFormatVao();
        GLSMVertexInput.glVertexAttribPointer(SEPARATE_ATTRIB, 3, GL11.GL_FLOAT, false, 0, 4L);
    }

    private static void resetSeparateBinding() {
        bindSeparateFormatVao();
        GLSMVertexInput.glBindVertexBuffers(SEPARATE_BINDING, 1, null, null, null);
    }

    private static void popBufferlessFormat() {
        scratchVao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(scratchVao);
        bindScratchBuffer(GL15.GL_ARRAY_BUFFER);
        GLSMVertexInput.glVertexAttribFormat(SEPARATE_ATTRIB, 3, GL11.GL_FLOAT, false, 0);
        GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        GLSMVertexInput.glVertexAttribFormat(SEPARATE_ATTRIB, 2, GL11.GL_SHORT, false, 0);
        GLSMAttribStack.glPopClientAttrib();
    }

    private static void resetCurrentAttrib() {
        GLSMCurrentAttribs.glVertexAttrib4f(CURRENT_ATTRIB, 0.0f, 0.0f, 0.0f, 1.0f);
    }

    private static void bindDistantHorizonsVao() {
        scratchVao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(scratchVao);
        GLSMVertexInput.glVertexAttribIFormat(0, 4, GL11.GL_UNSIGNED_SHORT, 0);
        GLSMVertexInput.glVertexAttribBinding(0, 0);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glVertexAttribFormat(1, 4, GL11.GL_UNSIGNED_BYTE, true, 8);
        GLSMVertexInput.glVertexAttribBinding(1, 0);
        GLSMVertexInput.glEnableVertexAttribArray(1);
        GLSMVertexInput.glVertexAttribIFormat(2, 4, GL11.GL_UNSIGNED_BYTE, 12);
        GLSMVertexInput.glVertexAttribBinding(2, 0);
        GLSMVertexInput.glEnableVertexAttribArray(2);
        bindScratchBuffer(GL15.GL_ARRAY_BUFFER);
        GLSMVertexInput.glBindVertexBuffer(0, scratchBuffer, 0L, 16);
    }

    private static Row distantHorizons(String label, int pname, Form form, int index) {
        return indexed(label, 43, GLSM_StateQueryParity_GLTest::bindDistantHorizonsVao, GLSM_StateQueryParity_GLTest::releaseSeparateFormatVao, pname, form, index);
    }

    private static void releaseSeparateFormatVao() {
        GLSMVertexInput.glBindVertexArray(0);
        GLSMVertexInput.glDeleteVertexArrays(scratchVao);
        releaseScratchBuffer(GL15.GL_ARRAY_BUFFER);
    }

    private static Row separateAttrib(String label, Runnable set, int pname) {
        return indexed(label, 43, set, GLSM_StateQueryParity_GLTest::releaseSeparateFormatVao, pname, Form.VERTEX_ATTRIB, SEPARATE_ATTRIB);
    }

    private static Row separateBinding(String label, int minVersion, Runnable set, int pname, Form form, int index) {
        return indexed(label, minVersion, set, GLSM_StateQueryParity_GLTest::releaseSeparateFormatVao, pname, form, index);
    }

    private static void backStencilFunc() {
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NOTEQUAL, 5, 0x0F);
    }

    private static void defaultBackStencilFunc() {
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_ALWAYS, 0, ALL_BITS);
    }

    private static void backStencilOp() {
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR);
    }

    private static void defaultBackStencilOp() {
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
    }

    private static Row backFunc(String label, int pname) {
        return row(label, 20, GLSM_StateQueryParity_GLTest::backStencilFunc, GLSM_StateQueryParity_GLTest::defaultBackStencilFunc, pname, Form.INT);
    }

    private static Row backOp(String label, int pname) {
        return row(label, 20, GLSM_StateQueryParity_GLTest::backStencilOp, GLSM_StateQueryParity_GLTest::defaultBackStencilOp, pname, Form.INT);
    }

    private static void blendFuncBuffer1() {
        GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_SRC_COLOR, GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE_MINUS_DST_COLOR);
    }

    private static void defaultBlendFuncBuffer1() {
        GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
    }

    private static void blendEquationBuffer1() {
        GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_SUBTRACT, GL14.GL_MAX);
    }

    private static void defaultBlendEquationBuffer1() {
        GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
    }

    private static void viewportIndex1() {
        GLSMQueries.glGetFloati_v(GL11.GL_VIEWPORT, 1, SAVED_VIEWPORT);
        GLSMRasterizer.glViewportIndexedf(1, 3.0f, 4.0f, 50.0f, 60.0f);
    }

    private static void restoreViewportIndex1() {
        GLSMRasterizer.glViewportIndexedf(1, SAVED_VIEWPORT[0], SAVED_VIEWPORT[1], SAVED_VIEWPORT[2], SAVED_VIEWPORT[3]);
    }

    private static void scissorIndex1() {
        GLSMQueries.glGetIntegeri_v(GL11.GL_SCISSOR_BOX, 1, SAVED_SCISSOR);
        GLSMRasterizer.glScissorIndexed(1, 2, 3, 40, 50);
    }

    private static void restoreScissorIndex1() {
        GLSMRasterizer.glScissorIndexed(1, SAVED_SCISSOR[0], SAVED_SCISSOR[1], SAVED_SCISSOR[2], SAVED_SCISSOR[3]);
    }

    private static void depthRangeIndex1() {
        GLSMQueries.glGetDoublei_v(GL11.GL_DEPTH_RANGE, 1, SAVED_RANGE);
        GLSMDepthStencilAlpha.glDepthRangeIndexed(1, 0.25, 0.75);
    }

    private static void restoreDepthRangeIndex1() {
        GLSMDepthStencilAlpha.glDepthRangeIndexed(1, SAVED_RANGE[0], SAVED_RANGE[1]);
    }

    private static void activateUnitsThatDoNotExist() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
        GLSMTextures.glActiveTexture(0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + GLStateManager.MAX_ACTIVE_TEXTURE_UNITS);
    }

    private static void clipControlUpperLeft() {
        GLSMRasterizer.glClipControl(GL20.GL_UPPER_LEFT, GL45.GL_ZERO_TO_ONE);
    }

    private static void clipControlDefault() {
        GLSMRasterizer.glClipControl(GL20.GL_LOWER_LEFT, GL45.GL_NEGATIVE_ONE_TO_ONE);
    }

    static Stream<Row> rows() {
        final Runnable offset = () -> GLSMRasterizer.glPolygonOffset(2.5f, 3.5f);
        final Runnable noOffset = () -> GLSMRasterizer.glPolygonOffset(0.0f, 0.0f);
        final Runnable coverage = () -> GLSMRasterizer.glSampleCoverage(0.25f, true);
        final Runnable noCoverage = () -> GLSMRasterizer.glSampleCoverage(1.0f, false);
        final Runnable firstUnit = () -> GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        final IntConsumer polygonMode = mode -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, mode);
        final int[] viewport = new int[4];
        return Stream.of(
            row("active texture is an enum", 13, () -> GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3), firstUnit, GL13.GL_ACTIVE_TEXTURE, Form.INT),
            row("active texture after units that do not exist", 13, GLSM_StateQueryParity_GLTest::activateUnitsThatDoNotExist, firstUnit, GL13.GL_ACTIVE_TEXTURE, Form.INT),
            row("depth writemask off as an int", 11, () -> GLSMDepthStencilAlpha.glDepthMask(false), () -> GLSMDepthStencilAlpha.glDepthMask(true), GL11.GL_DEPTH_WRITEMASK, Form.INT),
            row("depth writemask on as an int", 11, () -> GLSMDepthStencilAlpha.glDepthMask(true), () -> {}, GL11.GL_DEPTH_WRITEMASK, Form.INT),
            faces("cull face mode", GL11.GL_CULL_FACE_MODE, GL11.GL_FRONT, GL11.GL_BACK, GLSMRasterizer::glCullFace, Form.INT),
            faces("polygon mode", GL11.GL_POLYGON_MODE, GL11.GL_LINE, GL11.GL_FILL, polygonMode, Form.INT),
            faces("polygon mode of both faces", GL11.GL_POLYGON_MODE, GL11.GL_LINE, GL11.GL_FILL, polygonMode, Form.INT4),
            row("viewport", 11, () -> {
                GLSMQueries.glGetInteger(GL11.GL_VIEWPORT, viewport);
                GLSMRasterizer.glViewport(3, 5, 17, 23);
            }, () -> GLSMRasterizer.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]), GL11.GL_VIEWPORT, Form.INT4),
            backFunc("stencil back func", GL20.GL_STENCIL_BACK_FUNC),
            backFunc("stencil back ref", GL20.GL_STENCIL_BACK_REF),
            backFunc("stencil back value mask", GL20.GL_STENCIL_BACK_VALUE_MASK),
            backOp("stencil back fail", GL20.GL_STENCIL_BACK_FAIL),
            backOp("stencil back pass depth fail", GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL),
            backOp("stencil back pass depth pass", GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS),
            row("stencil back writemask", 20, () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0x3C), () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, ALL_BITS), GL20.GL_STENCIL_BACK_WRITEMASK, Form.INT),
            row("polygon offset factor", 11, offset, noOffset, GL11.GL_POLYGON_OFFSET_FACTOR, Form.FLOAT),
            row("polygon offset units", 11, offset, noOffset, GL11.GL_POLYGON_OFFSET_UNITS, Form.FLOAT),
            pixelStore("pack alignment", GL11.GL_PACK_ALIGNMENT, 2, 4),
            pixelStore("pack row length", GL11.GL_PACK_ROW_LENGTH, 17, 0),
            pixelStore("pack skip rows", GL11.GL_PACK_SKIP_ROWS, 3, 0),
            pixelStore("pack skip pixels", GL11.GL_PACK_SKIP_PIXELS, 5, 0),
            pixelStore("pack image height", GL12.GL_PACK_IMAGE_HEIGHT, 9, 0),
            pixelStore("pack skip images", GL12.GL_PACK_SKIP_IMAGES, 2, 0),
            pixelStore("pack swap bytes", GL11.GL_PACK_SWAP_BYTES, 1, 0),
            pixelStore("pack lsb first", GL11.GL_PACK_LSB_FIRST, 1, 0),
            pixelStore("unpack alignment", GL11.GL_UNPACK_ALIGNMENT, 1, 4),
            pixelStore("unpack row length", GL11.GL_UNPACK_ROW_LENGTH, 64, 0),
            pixelStore("unpack skip rows", GL11.GL_UNPACK_SKIP_ROWS, 3, 0),
            pixelStore("unpack skip pixels", GL11.GL_UNPACK_SKIP_PIXELS, 2, 0),
            pixelStore("unpack image height", GL12.GL_UNPACK_IMAGE_HEIGHT, 9, 0),
            pixelStore("unpack skip images", GL12.GL_UNPACK_SKIP_IMAGES, 2, 0),
            pixelStore("unpack swap bytes", GL11.GL_UNPACK_SWAP_BYTES, 1, 0),
            pixelStore("unpack lsb first", GL11.GL_UNPACK_LSB_FIRST, 1, 0),
            row("provoking vertex", 32, () -> GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION), () -> GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION), GL32.GL_PROVOKING_VERTEX, Form.INT),
            toggled("primitive restart", 31, GL31.GL_PRIMITIVE_RESTART),
            row("primitive restart index", 31, () -> GLSMDraws.glPrimitiveRestartIndex(0x1234), () -> GLSMDraws.glPrimitiveRestartIndex(0), GL31.GL_PRIMITIVE_RESTART_INDEX, Form.INT),
            toggled("depth clamp", 32, GL32.GL_DEPTH_CLAMP),
            toggled("cube map seamless", 32, GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS),
            toggled("program point size", 32, GL32.GL_PROGRAM_POINT_SIZE),
            toggled("framebuffer sRGB", 30, GL30.GL_FRAMEBUFFER_SRGB),
            toggled("sample shading", 40, GL40.GL_SAMPLE_SHADING),
            row("min sample shading value", 40, () -> GLSMRasterizer.glMinSampleShading(0.75f), () -> GLSMRasterizer.glMinSampleShading(0.0f), GL40.GL_MIN_SAMPLE_SHADING_VALUE, Form.FLOAT),
            toggled("sample mask", 32, GL32.GL_SAMPLE_MASK),
            indexed("sample mask value", 32, () -> GLSMRasterizer.glSampleMaski(0, 0x5), () -> GLSMRasterizer.glSampleMaski(0, ALL_BITS), GL32.GL_SAMPLE_MASK_VALUE, Form.INT_INDEXED, 0),
            row("sample coverage value", 13, coverage, noCoverage, GL13.GL_SAMPLE_COVERAGE_VALUE, Form.FLOAT),
            row("sample coverage invert", 13, coverage, noCoverage, GL13.GL_SAMPLE_COVERAGE_INVERT, Form.BOOL),
            row("patch vertices", 40, () -> GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 7), () -> GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3), GL40.GL_PATCH_VERTICES, Form.INT),
            row("clamp read color", 30, () -> GLSMBlend.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL11.GL_TRUE), () -> GLSMBlend.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL30.GL_FIXED_ONLY), GL30.GL_CLAMP_READ_COLOR, Form.INT),
            savedBuffer("read buffer default framebuffer", 30, GL11.GL_READ_BUFFER, GL11.GL_NONE, GLSMFramebuffer::glReadBuffer),
            savedBuffer("draw buffer0 default framebuffer", 30, GL20.GL_DRAW_BUFFER0, GL11.GL_NONE, GLSMFramebuffer::glDrawBuffer),
            framebuffer("read buffer created framebuffer", GL11.GL_READ_BUFFER),
            framebuffer("draw buffer0 created framebuffer", GL20.GL_DRAW_BUFFER0),
            framebuffer("draw buffer1 created framebuffer", GL20.GL_DRAW_BUFFER1),
            row("renderbuffer binding", 30, GLSM_StateQueryParity_GLTest::bindRenderbuffer, GLSM_StateQueryParity_GLTest::releaseRenderbuffer, GL30.GL_RENDERBUFFER_BINDING, Form.INT),
            boundBuffer("copy read buffer binding", 31, GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_READ_BUFFER_BINDING),
            boundBuffer("draw indirect buffer binding", 40, GL40.GL_DRAW_INDIRECT_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER_BINDING),
            boundBuffer("uniform buffer binding", 31, GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING),
            uniformRange("uniform buffer binding indexed", GL31.GL_UNIFORM_BUFFER_BINDING, Form.INT_INDEXED, UBO_SLOT),
            uniformRange("uniform buffer start indexed", GL31.GL_UNIFORM_BUFFER_START, Form.INT64_INDEXED, UBO_SLOT),
            uniformRange("uniform buffer size indexed", GL31.GL_UNIFORM_BUFFER_SIZE, Form.INT64_INDEXED, UBO_SLOT),
            indexed("blend enable buffer 1", 30, () -> GLSMEnable.glEnablei(GL11.GL_BLEND, 1), () -> GLSMEnable.glDisablei(GL11.GL_BLEND, 1), GL11.GL_BLEND, Form.BOOL_INDEXED, 1),
            indexed("blend src rgb buffer 1", 40, GLSM_StateQueryParity_GLTest::blendFuncBuffer1, GLSM_StateQueryParity_GLTest::defaultBlendFuncBuffer1, GL14.GL_BLEND_SRC_RGB, Form.INT_INDEXED, 1),
            indexed("blend dst alpha buffer 1", 40, GLSM_StateQueryParity_GLTest::blendFuncBuffer1, GLSM_StateQueryParity_GLTest::defaultBlendFuncBuffer1, GL14.GL_BLEND_DST_ALPHA, Form.INT_INDEXED, 1),
            indexed("blend equation rgb buffer 1", 40, GLSM_StateQueryParity_GLTest::blendEquationBuffer1, GLSM_StateQueryParity_GLTest::defaultBlendEquationBuffer1, GL14.GL_BLEND_EQUATION, Form.INT_INDEXED, 1),
            indexed("blend equation alpha buffer 1", 40, GLSM_StateQueryParity_GLTest::blendEquationBuffer1, GLSM_StateQueryParity_GLTest::defaultBlendEquationBuffer1, GL20.GL_BLEND_EQUATION_ALPHA, Form.INT_INDEXED, 1),
            indexed("color writemask buffer 1", 30, () -> GLSMBlend.glColorMaski(1, true, false, true, false), () -> GLSMBlend.glColorMaski(1, true, true, true, true), GL11.GL_COLOR_WRITEMASK, Form.BOOL4_INDEXED, 1),
            indexed("viewport index 1", 41, GLSM_StateQueryParity_GLTest::viewportIndex1, GLSM_StateQueryParity_GLTest::restoreViewportIndex1, GL11.GL_VIEWPORT, Form.FLOAT4_INDEXED, 1),
            indexed("scissor box index 1", 41, GLSM_StateQueryParity_GLTest::scissorIndex1, GLSM_StateQueryParity_GLTest::restoreScissorIndex1, GL11.GL_SCISSOR_BOX, Form.INT4_INDEXED, 1),
            indexed("depth range index 1", 41, GLSM_StateQueryParity_GLTest::depthRangeIndex1, GLSM_StateQueryParity_GLTest::restoreDepthRangeIndex1, GL11.GL_DEPTH_RANGE, Form.DOUBLE2_INDEXED, 1),
            row("clip origin", 45, GLSM_StateQueryParity_GLTest::clipControlUpperLeft, GLSM_StateQueryParity_GLTest::clipControlDefault, GL45.GL_CLIP_ORIGIN, Form.INT),
            separateAttrib("vertex attrib binding", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL43.GL_VERTEX_ATTRIB_BINDING),
            separateAttrib("vertex attrib relative offset", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET),
            separateAttrib("vertex attrib array size from format", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE),
            separateAttrib("vertex attrib array type from format", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE),
            separateAttrib("vertex attrib array normalized from format", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED),
            separateAttrib("vertex attrib array integer from format", GLSM_StateQueryParity_GLTest::bindIntegerFormatVao, GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER),
            separateAttrib("vertex attrib array buffer through the binding", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING),
            separateAttrib("vertex attrib array divisor through the binding", GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR),
            separateAttrib("pointer resets the attrib binding", GLSM_StateQueryParity_GLTest::repointSeparateAttrib, GL43.GL_VERTEX_ATTRIB_BINDING),
            separateAttrib("pointer resets the relative offset", GLSM_StateQueryParity_GLTest::repointSeparateAttrib, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET),
            separateBinding("vertex binding buffer", 43, GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GLSMQueries.GL_VERTEX_BINDING_BUFFER, Form.INT_INDEXED, SEPARATE_BINDING),
            separateBinding("vertex binding offset", 43, GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL43.GL_VERTEX_BINDING_OFFSET, Form.INT64_INDEXED, SEPARATE_BINDING),
            separateBinding("vertex binding stride", 43, GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL43.GL_VERTEX_BINDING_STRIDE, Form.INT_INDEXED, SEPARATE_BINDING),
            separateBinding("vertex binding divisor", 43, GLSM_StateQueryParity_GLTest::bindSeparateFormatVao, GL43.GL_VERTEX_BINDING_DIVISOR, Form.INT_INDEXED, SEPARATE_BINDING),
            separateBinding("pointer binding stride is the element size", 43, GLSM_StateQueryParity_GLTest::repointSeparateAttrib, GL43.GL_VERTEX_BINDING_STRIDE, Form.INT_INDEXED, SEPARATE_ATTRIB),
            separateBinding("pointer binding offset is the pointer", 43, GLSM_StateQueryParity_GLTest::repointSeparateAttrib, GL43.GL_VERTEX_BINDING_OFFSET, Form.INT64_INDEXED, SEPARATE_ATTRIB),
            separateBinding("multi-bind without buffers resets the stride", 44, GLSM_StateQueryParity_GLTest::resetSeparateBinding, GL43.GL_VERTEX_BINDING_STRIDE, Form.INT_INDEXED, SEPARATE_BINDING),
            indexed("client-attrib pop restores a bufferless attrib size", 43, GLSM_StateQueryParity_GLTest::popBufferlessFormat, GLSM_StateQueryParity_GLTest::releaseSeparateFormatVao, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE, Form.VERTEX_ATTRIB, SEPARATE_ATTRIB),
            indexed("client-attrib pop restores a bufferless attrib type", 43, GLSM_StateQueryParity_GLTest::popBufferlessFormat, GLSM_StateQueryParity_GLTest::releaseSeparateFormatVao, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE, Form.VERTEX_ATTRIB, SEPARATE_ATTRIB),
            indexed("current vertex attrib default", 30, () -> {}, () -> {}, GL20.GL_CURRENT_VERTEX_ATTRIB, Form.VERTEX_ATTRIB_FLOAT4, CURRENT_ATTRIB + 1),
            indexed("current vertex attrib float", 30, () -> GLSMCurrentAttribs.glVertexAttrib4f(CURRENT_ATTRIB, 1.5f, -2.0f, 3.25f, 4.0f), GLSM_StateQueryParity_GLTest::resetCurrentAttrib, GL20.GL_CURRENT_VERTEX_ATTRIB, Form.VERTEX_ATTRIB_FLOAT4, CURRENT_ATTRIB),
            indexed("current vertex attrib integer form", 30, () -> GLSMCurrentAttribs.glVertexAttribI4i(CURRENT_ATTRIB, 1, -2, 3, 4), GLSM_StateQueryParity_GLTest::resetCurrentAttrib, GL20.GL_CURRENT_VERTEX_ATTRIB, Form.VERTEX_ATTRIB_IINT4, CURRENT_ATTRIB),
            indexed("current vertex attrib normalized ubyte", 30, () -> GLSMCurrentAttribs.glVertexAttrib4Nub(CURRENT_ATTRIB, (byte) 255, (byte) 0, (byte) 51, (byte) 102), GLSM_StateQueryParity_GLTest::resetCurrentAttrib, GL20.GL_CURRENT_VERTEX_ATTRIB, Form.VERTEX_ATTRIB_FLOAT4, CURRENT_ATTRIB),
            indexed("current vertex attrib as integers", 30, () -> GLSMCurrentAttribs.glVertexAttrib3f(CURRENT_ATTRIB, 1.0f, -2.0f, 3.0f), GLSM_StateQueryParity_GLTest::resetCurrentAttrib, GL20.GL_CURRENT_VERTEX_ATTRIB, Form.VERTEX_ATTRIB_INT4, CURRENT_ATTRIB),
            distantHorizons("DH attrib 1 binding", GL43.GL_VERTEX_ATTRIB_BINDING, Form.VERTEX_ATTRIB, 1),
            distantHorizons("DH attrib 2 relative offset", GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET, Form.VERTEX_ATTRIB, 2),
            distantHorizons("DH attrib 0 integer", GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER, Form.VERTEX_ATTRIB, 0),
            distantHorizons("DH attrib 1 normalized", GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, Form.VERTEX_ATTRIB, 1),
            distantHorizons("DH attrib 2 buffer through binding 0", GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING, Form.VERTEX_ATTRIB, 2),
            distantHorizons("DH attrib 2 type", GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE, Form.VERTEX_ATTRIB, 2),
            distantHorizons("DH binding 0 stride", GL43.GL_VERTEX_BINDING_STRIDE, Form.INT_INDEXED, 0),
            distantHorizons("DH binding 0 buffer", GLSMQueries.GL_VERTEX_BINDING_BUFFER, Form.INT_INDEXED, 0),
            separateBinding("multi-bind without buffers resets the buffer", 44, GLSM_StateQueryParity_GLTest::resetSeparateBinding, GLSMQueries.GL_VERTEX_BINDING_BUFFER, Form.INT_INDEXED, SEPARATE_BINDING)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void glsmAnswersLikeTheDriver(Row row) {
        assumeTrue(glVersion() >= row.minVersion(), () -> row.label() + " needs GL " + row.minVersion());
        try {
            row.set().run();
            final String expected = row.form().driver(row.pname(), row.index());
            assertEquals(expected, row.form().glsm(row.pname(), row.index()), () -> row.label() + " via " + row.form());
        } finally {
            row.restore().run();
        }
    }
}
