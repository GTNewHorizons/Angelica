package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.dsa.DSAUnsupported;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_BLEND;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_BUFFER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_COLOR_MASK;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_FRAMEBUFFER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_LOGIC_OP;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_RASTER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_SHADER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_STENCIL;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_TEXTURE;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_VERTEX_INPUT;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_VIEWPORT;
import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_DirtyTracking_UnitTest {

    @BeforeEach
    void pushTrackedState() {
        GLSMAttribStack.glPushAttrib(GL11.GL_LIGHTING_BIT | GL11.GL_FOG_BIT | GL11.GL_CURRENT_BIT);
    }

    @AfterEach
    void popTrackedState() {
        GLSMAttribStack.glPopAttrib();
    }

    private static final int POSITION_LOC = VertexFormatElement.Usage.POSITION.getAttributeLocation();
    private static final int ATTRIB = 7;
    private static final int BINDING = 9;
    private static final int NO_GROUP = -1;
    private static final int RELEASE_DELAY_FRAMES = Reflect.getStatic(GLSMTextureLifetime.class, "RELEASE_DELAY_FRAMES");

    private static int vao;
    private static int buffer;
    private static int texture;
    private static int scratchTexture;
    private static int sampler;
    private static int framebuffer;
    private static int framebufferB;
    private static int programA;
    private static int programB;
    private static int doomedTexture;
    private static int doomedFramebuffer;

    @BeforeEach
    void createObjects() {
        vao = GLSMVertexInput.glGenVertexArrays();
        buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, new float[24], GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        texture = GLSMTextures.glGenTextures();
        scratchTexture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, scratchTexture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        framebufferB = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebufferB);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        sampler = GLSMTextures.glGenSamplers();
        programA = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
        programB = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
    }

    @AfterEach
    void deleteObjects() {
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(programA);
        GLSMPrograms.glDeleteProgram(programB);
        GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        GLSMFramebuffer.glDeleteFramebuffers(framebufferB);
        GLSMTextures.glDeleteSamplers(sampler);
        GLSMTextures.glDeleteTextures(texture);
        GLSMTextures.glDeleteTextures(scratchTexture);
        GLSMBuffers.glDeleteBuffers(buffer);
        GLSMVertexInput.glDeleteVertexArrays(vao);
    }

    private record Change(String label, int group, Runnable reset, Runnable change, int attribBits, int clientBits, BooleanSupplier supported) {
        Change(String label, int group, Runnable reset, Runnable change, int attribBits, int clientBits) {
            this(label, group, reset, change, attribBits, clientBits, () -> true);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    static Stream<Change> changes() {
        return Stream.of(
            new Change("blend func", GEN_BLEND, () -> GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO), () -> GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA), GL11.GL_COLOR_BUFFER_BIT, 0),
            new Change("blend equation", GEN_BLEND, () -> GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD), () -> GLSMBlend.glBlendEquation(GL14.GL_MAX), 0, 0),
            new Change("blend color", GEN_BLEND, () -> GLSMBlend.glBlendColor(0.0f, 0.0f, 0.0f, 0.0f), () -> GLSMBlend.glBlendColor(0.5f, 0.0f, 0.0f, 1.0f), 0, 0),
            new Change("blend enable", GEN_BLEND, () -> GLSMEnable.glDisable(GL11.GL_BLEND), () -> GLSMEnable.glEnable(GL11.GL_BLEND), 0, 0),
            new Change("per-buffer blend enable", GEN_BLEND, () -> GLSMEnable.glDisablei(GL11.GL_BLEND, 1), () -> GLSMEnable.glEnablei(GL11.GL_BLEND, 1), 0, 0),
            new Change("per-buffer blend func", GEN_BLEND, () -> GLSMBlend.glBlendFunci(1, GL11.GL_ONE, GL11.GL_ZERO), () -> GLSMBlend.glBlendFunci(1, GL11.GL_ONE, GL11.GL_ONE), 0, 0),
            new Change("per-buffer blend equation", GEN_BLEND, () -> GLSMBlend.glBlendEquationi(1, GL14.GL_FUNC_ADD), () -> GLSMBlend.glBlendEquationi(1, GL14.GL_MAX), 0, 0),
            new Change("color mask", GEN_COLOR_MASK, () -> GLSMBlend.glColorMask(true, true, true, true), () -> GLSMBlend.glColorMask(true, false, true, true), GL11.GL_COLOR_BUFFER_BIT, 0),
            new Change("per-buffer color mask", GEN_COLOR_MASK, () -> GLSMBlend.glColorMaski(1, true, true, true, true), () -> GLSMBlend.glColorMaski(1, false, true, true, true), 0, 0),
            new Change("depth func", GEN_DEPTH, () -> GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS), () -> GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL), GL11.GL_DEPTH_BUFFER_BIT, 0),
            new Change("depth mask", GEN_DEPTH, () -> GLSMDepthStencilAlpha.glDepthMask(true), () -> GLSMDepthStencilAlpha.glDepthMask(false), 0, 0),
            new Change("depth test", GEN_DEPTH, () -> GLSMEnable.glDisable(GL11.GL_DEPTH_TEST), () -> GLSMEnable.glEnable(GL11.GL_DEPTH_TEST), 0, 0),
            new Change("depth range", GEN_DEPTH, () -> GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0), () -> GLSMDepthStencilAlpha.glDepthRange(0.25, 0.75), 0, 0),
            new Change("indexed depth range", GEN_DEPTH, () -> GLSMDepthStencilAlpha.glDepthRangeIndexed(1, 0.0, 1.0), () -> GLSMDepthStencilAlpha.glDepthRangeIndexed(1, 0.25, 0.75), 0, 0),
            new Change("depth clamp", GEN_DEPTH, () -> GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP), () -> GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP), 0, 0),
            new Change("stencil func", GEN_STENCIL, () -> GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFF), () -> GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_EQUAL, 1, 0xFF), GL11.GL_STENCIL_BUFFER_BIT, 0),
            new Change("stencil op", GEN_STENCIL, () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP), () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_REPLACE), 0, 0),
            new Change("stencil test", GEN_STENCIL, () -> GLSMEnable.glDisable(GL11.GL_STENCIL_TEST), () -> GLSMEnable.glEnable(GL11.GL_STENCIL_TEST), 0, 0),
            new Change("cull face", GEN_RASTER, () -> GLSMRasterizer.glCullFace(GL11.GL_BACK), () -> GLSMRasterizer.glCullFace(GL11.GL_FRONT), GL11.GL_POLYGON_BIT, 0),
            new Change("front face", GEN_RASTER, () -> GLSMRasterizer.glFrontFace(GL11.GL_CCW), () -> GLSMRasterizer.glFrontFace(GL11.GL_CW), 0, 0),
            new Change("cull enable", GEN_RASTER, () -> GLSMEnable.glDisable(GL11.GL_CULL_FACE), () -> GLSMEnable.glEnable(GL11.GL_CULL_FACE), 0, 0),
            new Change("polygon mode", GEN_RASTER, () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL), () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE), 0, 0),
            new Change("polygon offset", GEN_RASTER, () -> GLSMRasterizer.glPolygonOffset(0.0f, 0.0f), () -> GLSMRasterizer.glPolygonOffset(1.0f, 1.0f), 0, 0),
            new Change("polygon offset fill", GEN_RASTER, () -> GLSMEnable.glDisable(GL11.GL_POLYGON_OFFSET_FILL), () -> GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL), 0, 0),
            new Change("point size", GEN_RASTER, () -> GLSMRasterizer.glPointSize(1.0f), () -> GLSMRasterizer.glPointSize(4.0f), 0, 0),
            new Change("provoking vertex", GEN_RASTER, () -> GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION), () -> GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION), 0, 0),
            new Change("primitive restart index", GEN_RASTER, () -> GLSMDraws.glPrimitiveRestartIndex(0), () -> GLSMDraws.glPrimitiveRestartIndex(0xFFFF), 0, 0),
            new Change("primitive restart", GEN_RASTER, () -> GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART), () -> GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART), 0, 0),
            new Change("rasterizer discard", GEN_RASTER, () -> GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD), () -> GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD), 0, 0),
            new Change("dither", GEN_RASTER, () -> GLSMEnable.glEnable(GL11.GL_DITHER), () -> GLSMEnable.glDisable(GL11.GL_DITHER), 0, 0),
            new Change("sample coverage", GEN_RASTER, () -> GLSMRasterizer.glSampleCoverage(1.0f, false), () -> GLSMRasterizer.glSampleCoverage(0.5f, true), 0, 0),
            new Change("sample mask", GEN_RASTER, () -> GLSMRasterizer.glSampleMaski(0, 0xFFFFFFFF), () -> GLSMRasterizer.glSampleMaski(0, 1), 0, 0),
            new Change("viewport", GEN_VIEWPORT, () -> GLSMRasterizer.glViewport(0, 0, 64, 64), () -> GLSMRasterizer.glViewport(0, 0, 32, 32), GL11.GL_VIEWPORT_BIT, 0),
            new Change("scissor box", GEN_VIEWPORT, () -> GLSMRasterizer.glScissor(0, 0, 64, 64), () -> GLSMRasterizer.glScissor(0, 0, 32, 32), 0, 0),
            new Change("scissor test", GEN_VIEWPORT, () -> GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST), () -> GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST), 0, 0),
            new Change("indexed viewport", GEN_VIEWPORT, () -> GLSMRasterizer.glViewportIndexedf(1, 0.0f, 0.0f, 64.0f, 64.0f), () -> GLSMRasterizer.glViewportIndexedf(1, 0.0f, 0.0f, 32.0f, 32.0f), 0, 0),
            new Change("indexed scissor box", GEN_VIEWPORT, () -> GLSMRasterizer.glScissorIndexed(1, 0, 0, 64, 64), () -> GLSMRasterizer.glScissorIndexed(1, 0, 0, 32, 32), 0, 0),
            new Change("per-viewport scissor test", GEN_VIEWPORT, () -> GLSMEnable.glDisablei(GL11.GL_SCISSOR_TEST, 1), () -> GLSMEnable.glEnablei(GL11.GL_SCISSOR_TEST, 1), 0, 0),
            new Change("logic op", GEN_LOGIC_OP, () -> GLSMBlend.glLogicOp(GL11.GL_COPY), () -> GLSMBlend.glLogicOp(GL11.GL_XOR), GL11.GL_COLOR_BUFFER_BIT, 0),
            new Change("logic op enable", GEN_LOGIC_OP, () -> GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP), () -> GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP), 0, 0),
            new Change("vertex array", GEN_VERTEX_INPUT, () -> GLSMVertexInput.glBindVertexArray(0), () -> GLSMVertexInput.glBindVertexArray(vao), 0, 0),
            new Change("element buffer", GEN_VERTEX_INPUT, () -> GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0), () -> GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer), 0, 0),
            new Change("attrib pointer", GEN_VERTEX_INPUT, () -> pointAttrib(0L), () -> pointAttrib(16L), 0, 0),
            new Change("attrib enable", GEN_VERTEX_INPUT, () -> enableAttrib(false), () -> enableAttrib(true), 0, 0),
            new Change("attrib divisor", GEN_VERTEX_INPUT, () -> attribDivisor(0), () -> attribDivisor(1), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT),
            new Change("vertex buffer binding", GEN_VERTEX_INPUT, () -> bindVertexBuffer(0L), () -> bindVertexBuffer(16L), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL43),
            new Change("vertex buffers multi-bind", GEN_VERTEX_INPUT, () -> bindVertexBuffers(0L), () -> bindVertexBuffers(16L), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL44),
            new Change("attrib format", GEN_VERTEX_INPUT, () -> attribFormat(0), () -> attribFormat(4), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL43),
            new Change("attrib integer format", GEN_VERTEX_INPUT, () -> attribIFormat(4), () -> attribIFormat(2), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL43),
            new Change("attrib binding", GEN_VERTEX_INPUT, () -> attribBinding(ATTRIB), () -> attribBinding(BINDING), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL43),
            new Change("binding divisor", GEN_VERTEX_INPUT, () -> bindingDivisor(0), () -> bindingDivisor(1), 0, GL11.GL_CLIENT_VERTEX_ARRAY_BIT, GLSM_DirtyTracking_UnitTest::hasGL43),
            new Change("texture binding", GEN_TEXTURE, () -> bindTexture(0), () -> bindTexture(scratchTexture), GL11.GL_TEXTURE_BIT, 0),
            new Change("sampler binding", GEN_TEXTURE, () -> GLSMTextures.glBindSampler(5, 0), () -> GLSMTextures.glBindSampler(5, sampler), 0, 0),
            new Change("image binding", GEN_TEXTURE, () -> bindImage(0), () -> bindImage(scratchTexture), 0, 0, GLSM_DirtyTracking_UnitTest::hasGL42),
            new Change("seamless cube maps", GEN_TEXTURE, () -> GLSMEnable.glDisable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS), () -> GLSMEnable.glEnable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS), 0, 0),
            new Change("uniform buffer binding", GEN_BUFFER, () -> GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, 0), () -> GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, buffer), 0, 0),
            new Change("draw indirect buffer", GEN_BUFFER, () -> GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0), () -> GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, buffer), 0, 0),
            new Change("draw framebuffer", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0), () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer), 0, 0),
            new Change("read framebuffer", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0), () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer), 0, 0),
            new Change("draw buffer", GEN_FRAMEBUFFER, () -> drawBuffer(GLSMFramebuffer.DEFAULT_DRAW_BUFFER), () -> drawBuffer(GL11.GL_NONE), GL11.GL_COLOR_BUFFER_BIT, 0),
            new Change("read buffer", GEN_FRAMEBUFFER, () -> readBuffer(GLSMFramebuffer.DEFAULT_DRAW_BUFFER), () -> readBuffer(GL11.GL_NONE), 0, 0),
            new Change("named framebuffer read buffer", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glNamedFramebufferReadBuffer(framebufferB, GL30.GL_COLOR_ATTACHMENT0), () -> GLSMFramebuffer.glNamedFramebufferReadBuffer(framebufferB, GL11.GL_NONE), 0, 0, GLSM_DirtyTracking_UnitTest::hasGL45),
            new Change("framebuffer sRGB", GEN_FRAMEBUFFER, () -> GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB), () -> GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB), 0, 0),
            new Change("program", GEN_SHADER, () -> GLSMPrograms.glUseProgram(programA), () -> GLSMPrograms.glUseProgram(programB), 0, 0)
        );
    }

    static Stream<Change> stackedChanges() {
        return changes().filter(c -> c.attribBits() != 0 || c.clientBits() != 0);
    }

    private static void pointAttrib(long offset) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMVertexInput.glVertexAttribPointer(ATTRIB, 4, GL11.GL_FLOAT, false, 16, offset);
    }

    private static void enableAttrib(boolean enabled) {
        GLSMVertexInput.glBindVertexArray(vao);
        if (enabled) {
            GLSMVertexInput.glEnableVertexAttribArray(ATTRIB);
        } else {
            GLSMVertexInput.glDisableVertexAttribArray(ATTRIB);
        }
    }

    private static void attribDivisor(int divisor) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribDivisor(ATTRIB, divisor);
    }

    private static boolean hasGL42() {
        return GLStateManager.capabilities.OpenGL42;
    }

    private static boolean hasGL45() {
        return GLStateManager.capabilities.OpenGL45;
    }

    private static boolean hasGL43() {
        return GLStateManager.capabilities.OpenGL43;
    }

    private static boolean hasGL44() {
        return GLStateManager.capabilities.OpenGL44;
    }

    private static void bindVertexBuffer(long offset) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glBindVertexBuffer(BINDING, buffer, offset, 16);
    }

    private static void bindVertexBuffers(long offset) {
        GLSMVertexInput.glBindVertexArray(vao);
        final PointerBuffer offsets = BufferUtils.createPointerBuffer(1);
        offsets.put(0, offset);
        GLSMVertexInput.glBindVertexBuffers(BINDING, new int[] {buffer}, offsets, new int[] {16});
    }

    private static void attribFormat(int relativeOffset) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribFormat(ATTRIB, 4, GL11.GL_FLOAT, false, relativeOffset);
    }

    private static void attribIFormat(int size) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribIFormat(ATTRIB, size, GL11.GL_INT, 0);
    }

    private static void attribBinding(int binding) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribBinding(ATTRIB, binding);
    }

    private static void bindingDivisor(int divisor) {
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexBindingDivisor(BINDING, divisor);
    }

    private static void bindImage(int name) {
        GLSMTextures.glBindImageTexture(0, name, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
    }

    private static void bindTexture(int name) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, name);
    }

    private static void drawBuffer(int mode) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDrawBuffer(mode);
    }

    private static void readBuffer(int mode) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        GLSMFramebuffer.glReadBuffer(mode);
    }

    private static int generation(int group) {
        return GLStateManager.ctx().generations[group];
    }

    private static int driverInteger(int pname) {
        return GL11.glGetInteger(pname);
    }

    private static void isolated(Runnable body) {
        GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GLSMAttribStack.glPushClientAttrib(GL11.GL_ALL_CLIENT_ATTRIB_BITS);
        try {
            body.run();
        } finally {
            GLSMAttribStack.glPopClientAttrib();
            GLSMAttribStack.glPopAttrib();
        }
    }

    private static void push(Change row) {
        if (row.attribBits() != 0) GLSMAttribStack.glPushAttrib(row.attribBits());
        if (row.clientBits() != 0) GLSMAttribStack.glPushClientAttrib(row.clientBits());
    }

    private static void pop(Change row) {
        if (row.clientBits() != 0) GLSMAttribStack.glPopClientAttrib();
        if (row.attribBits() != 0) GLSMAttribStack.glPopAttrib();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void changeBumpsItsGroupOnceAndRepeatDoesNot(Change row) {
        assumeTrue(row.supported().getAsBoolean(), () -> row.label() + " is not supported on this context");
        isolated(() -> {
            row.reset().run();
            final int before = generation(row.group());
            row.change().run();
            assertEquals(before + 1, generation(row.group()), row.label() + ": a change bumps once");
            row.change().run();
            assertEquals(before + 1, generation(row.group()), row.label() + ": repeating the value does not bump");
            row.reset().run();
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stackedChanges")
    void popBumpsOnlyWhenTheGroupMovedInsideThePush(Change row) {
        assumeTrue(row.supported().getAsBoolean(), () -> row.label() + " is not supported on this context");
        isolated(() -> {
            row.reset().run();
            final int before = generation(row.group());
            push(row);
            pop(row);
            assertEquals(before, generation(row.group()), row.label() + ": a pop without a change does not bump");
            push(row);
            row.change().run();
            final int changed = generation(row.group());
            pop(row);
            assertNotEquals(changed, generation(row.group()), row.label() + ": a pop restoring a change bumps");
            row.reset().run();
        });
    }

    private record RawSite(String label, int group, Runnable setup, Runnable operation, IntSupplier cached, IntSupplier driver, boolean restores) {
        @Override
        public String toString() {
            return label;
        }
    }

    static Stream<RawSite> rawSites() {
        return Stream.of(
            new RawSite("depth peel", GEN_DEPTH, () -> peel(DepthPeel.Pass.DEPTH), () -> drawThen(() -> DepthPeel.setPass(DepthPeel.Pass.OFF, false)), () -> GLSMDepthStencilAlpha.getDepthState().getFunc(), () -> driverInteger(GL11.GL_DEPTH_FUNC), true),
            new RawSite("depth echo", GEN_FRAMEBUFFER, () -> armEcho(0), () -> drawThen(DepthEcho::disarm), GLSMFramebuffer::getDrawFramebuffer, () -> driverInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), true),
            new RawSite("depth echo replay", GEN_DEPTH, () -> armReplay(), () -> drawThen(DepthEcho::disarm), () -> GLSMDepthStencilAlpha.getDepthState().isEnabled() ? 1 : 0, () -> GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK) ? 1 : 0, true),
            new RawSite("quad index buffer", GEN_VERTEX_INPUT, () -> bindDrawArrays(), () -> GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, 4), () -> GLStateManager.ctx().vaos.boundEBO, () -> driverInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING), true),
            new RawSite("unaligned quad index buffer", GEN_VERTEX_INPUT, () -> bindDrawArrays(), () -> GLSMDraws.glDrawArrays(GL11.GL_QUADS, 1, 4), () -> GLStateManager.ctx().vaos.boundEBO, () -> driverInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING), true),
            new RawSite("bind-for-edit texture upload", GEN_TEXTURE, () -> bindTexture(texture), () -> new DSAUnsupported().textureImage2D(scratchTexture, GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null), () -> boundTexture2D(), () -> GlTestSupport.driverTextureBinding(GLSMTextures.getActiveTextureUnit()), true),
            new RawSite("bind-for-edit draw buffers", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0), () -> new DSAUnsupported().drawBuffers(framebufferB, colorAttachment0()), GLSMFramebuffer::getDrawFramebuffer, () -> driverInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), true),
            new RawSite("texture delete off the active unit", GEN_TEXTURE, () -> bindDoomedTextureOnUnit(2), () -> GLSMTextures.glDeleteTextures(doomedTexture), GLSMTextures::getActiveTextureUnit, () -> driverInteger(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0, true),
            new RawSite("deferred texture release", GEN_TEXTURE, () -> deleteDoomedTextureUnder(scratchTexture), () -> framesPass(RELEASE_DELAY_FRAMES), () -> boundTexture2D(), () -> GlTestSupport.driverTextureBinding(GLSMTextures.getActiveTextureUnit()), true),
            new RawSite("framebuffer texture readback", GEN_FRAMEBUFFER, () -> bindTexture(scratchTexture), () -> Reflect.invokeStatic(GLSMTextures.class, "getTexImageViaFboReadPixels", new Class<?>[] {int.class, int.class, int.class, int.class, Buffer.class}, GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4)), GLSMFramebuffer::getReadFramebuffer, () -> driverInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), true),
            new RawSite("pixel unpack suspend", NO_GROUP, () -> uploadSource(), () -> GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4)), () -> GLStateManager.ctx().boundPixelUnpackBuffer, () -> driverInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING), true),
            new RawSite("pixel pack suspend", NO_GROUP, () -> GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer), () -> GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4)), () -> GLStateManager.ctx().boundPixelPackBuffer, () -> driverInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), true),
            new RawSite("bound framebuffer attach", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebufferB), () -> GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, scratchTexture, 0), GLSMFramebuffer::getDrawFramebuffer, () -> driverInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), true),
            new RawSite("named framebuffer attach", GEN_FRAMEBUFFER, () -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0), () -> GLSMFramebuffer.glNamedFramebufferTexture2DEXT(framebufferB, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, scratchTexture, 0), GLSMFramebuffer::getDrawFramebuffer, () -> driverInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), true),
            new RawSite("bound framebuffer delete", GEN_FRAMEBUFFER, () -> bindDoomedReadFramebuffer(), () -> GLSMFramebuffer.glDeleteFramebuffers(doomedFramebuffer), GLSMFramebuffer::getReadFramebuffer, () -> driverInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), false),
            new RawSite("converted quad arrays suspend variable restart", GEN_RASTER, () -> restartArrays(), () -> GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, 4), () -> cachedRestart(), () -> driverRestart(), true),
            new RawSite("converted quad elements suspend variable restart", GEN_RASTER, () -> restartElements(), () -> GLSMDraws.glDrawElements(GL11.GL_QUADS, 4, GL11.GL_UNSIGNED_SHORT, 0L), () -> cachedRestart(), () -> driverRestart(), true)
        );
    }

    private static void restartInputs(boolean restart, boolean fixedIndex, int index) {
        GLSMDraws.glPrimitiveRestartIndex(index);
        if (restart) GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        else GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
        if (fixedIndex) GLSMEnable.glEnable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        else if (hasGL43()) GLSMEnable.glDisable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
    }

    private static void restartArrays() {
        bindDrawArrays();
        restartInputs(true, false, 2);
    }

    private static void restartElements() {
        restartArrays();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer);
    }

    private static int cachedRestart() {
        return GLStateManager.ctx().primitiveRestartState.isEnabled() ? 1 : 0;
    }

    private static int driverRestart() {
        return GL11.glIsEnabled(GL31.GL_PRIMITIVE_RESTART) ? 1 : 0;
    }

    private record RestartDerivation(String label, Runnable inputs, int activeMask, int ushortIndex, BooleanSupplier supported) {
        RestartDerivation(String label, Runnable inputs, int activeMask, int ushortIndex) {
            this(label, inputs, activeMask, ushortIndex, () -> true);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    static Stream<RestartDerivation> restartDerivations() {
        return Stream.of(
            new RestartDerivation("index 0xFF", () -> restartInputs(true, false, 0xFF), 0b111, 0xFF),
            new RestartDerivation("index 0xFFFF", () -> restartInputs(true, false, 0xFFFF), 0b110, 0xFFFF),
            new RestartDerivation("index 0xFFFFFFFF", () -> restartInputs(true, false, 0xFFFFFFFF), 0b100, 0xFFFFFFFF),
            new RestartDerivation("restart disabled", () -> restartInputs(false, false, 7), 0, 7),
            new RestartDerivation("fixed index", () -> restartInputs(false, true, 7), 0b111, 0xFFFF, GLSM_DirtyTracking_UnitTest::hasGL43),
            new RestartDerivation("fixed index over variable", () -> restartInputs(true, true, 7), 0b111, 0xFFFF, GLSM_DirtyTracking_UnitTest::hasGL43),
            new RestartDerivation("client attrib pop", () -> popRestartInputs(), 0b111, 7),
            new RestartDerivation("display list replay", () -> replayRestartEnable(), 0b111, 7),
            new RestartDerivation("converted quad draw", () -> drawQuadsUnderRestart(), 0b111, 2)
        );
    }

    private static void popRestartInputs() {
        restartInputs(true, false, 7);
        GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        restartInputs(false, false, 0xFFFFFFFF);
        GLSMAttribStack.glPopClientAttrib();
    }

    private static void replayRestartEnable() {
        restartInputs(false, false, 7);
        final int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glEndList();
            GLSMDraws.glCallList(list);
        } finally {
            GLSMDraws.glDeleteLists(list, 1);
        }
    }

    private static void drawQuadsUnderRestart() {
        restartArrays();
        GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, 4);
    }

    private static String derivedRestart(int activeMask, int ushortIndex) {
        return "active 0b" + Integer.toBinaryString(activeMask) + " ushort index 0x" + Integer.toHexString(ushortIndex);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restartDerivations")
    void derivedRestartStateFollowsItsInputs(RestartDerivation row) {
        assumeTrue(row.supported().getAsBoolean(), () -> row.label() + " is not supported on this context");
        isolated(() -> {
            row.inputs().run();
            final GLContextState glCtx = GLStateManager.ctx();
            int active = 0;
            for (int slot = 0; slot < GLTypes.INDEX_TYPE_SLOTS; slot++) {
                if (glCtx.restartActive(GLTypes.indexTypeOfSlot(slot))) active |= 1 << slot;
            }
            assertEquals(derivedRestart(row.activeMask(), row.ushortIndex()), derivedRestart(active, glCtx.restartIndex(GL11.GL_UNSIGNED_SHORT)), row.label());
        });
    }

    private static void bindDrawArrays() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMVertexInput.glVertexAttribPointer(POSITION_LOC, 3, GL11.GL_FLOAT, false, 12, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(POSITION_LOC);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private static void drawThen(Runnable cleanup) {
        try {
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            cleanup.run();
        }
    }

    private static void peel(DepthPeel.Pass pass) {
        bindDrawArrays();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        DepthPeel.setPass(pass, false);
    }

    private static void armEcho(int drawFramebuffer) {
        bindDrawArrays();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMBlend.glColorMask(true, true, true, true);
        DepthEcho.arm(framebuffer, 0);
    }

    private static void armReplay() {
        armEcho(framebuffer);
        DepthEcho.beginReplay();
    }

    private static int boundTexture2D() {
        return GLSMTextures.getTextures().getTextureUnitBindings(GLSMTextures.getActiveTextureUnit()).getBinding(GL11.GL_TEXTURE_2D);
    }

    private static IntBuffer colorAttachment0() {
        final IntBuffer bufs = BufferUtils.createIntBuffer(1);
        bufs.put(0, GL30.GL_COLOR_ATTACHMENT0);
        return bufs;
    }

    private static void bindDoomedTextureOnUnit(int unit) {
        doomedTexture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, doomedTexture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static void deleteDoomedTextureUnder(int previous) {
        doomedTexture = GLSMTextures.glGenTextures();
        bindTexture(doomedTexture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        bindTexture(previous);
        GLSMTextures.glDeleteTextures(doomedTexture);
    }

    private static void framesPass(int frames) {
        for (int i = 0; i < frames; i++) GLSMTextureLifetime.onFrameEnd();
    }

    private static void uploadSource() {
        bindTexture(scratchTexture);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
    }

    private static void bindDoomedReadFramebuffer() {
        doomedFramebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, doomedFramebuffer);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rawSites")
    void internalStateChangesMoveTheGroupAndKeepTheCacheOnTheDriver(RawSite site) {
        isolated(() -> {
            site.setup().run();
            final int cached = site.cached().getAsInt();
            final int before = site.group() == NO_GROUP ? 0 : generation(site.group());
            site.operation().run();
            if (site.group() != NO_GROUP) assertNotEquals(before, generation(site.group()), site.label() + ": the group generation moved");
            if (site.restores()) assertEquals(cached, site.cached().getAsInt(), site.label() + ": the cache is back at its pre-operation value");
            assertEquals(site.driver().getAsInt(), site.cached().getAsInt(), site.label() + ": the cache matches the driver");
        });
    }

    @Test
    void nonTexture2DEditBindKeepsTheUnitLastTarget() {
        isolated(() -> {
            final int volume = GLSMTextures.glGenTextures();
            try {
                bindTexture(scratchTexture);
                final TextureBindingStack unit = GLSMTextures.getTextures().getTextureUnitBindings(0);
                final int before = generation(GEN_TEXTURE);
                new DSAUnsupported().texParameteri(volume, GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                assertNotEquals(before, generation(GEN_TEXTURE), "the edit bind moved the texture generation");
                assertEquals(scratchTexture, unit.getBinding(), "the unit still answers its last-bound texture");
                assertEquals(GL11.GL_TEXTURE_2D, unit.getTarget(), "the edit bind leaves the unit's last target");
                assertEquals(0, unit.getBinding(GL12.GL_TEXTURE_3D), "the edited target slot is restored");
            } finally {
                GLSMTextures.glDeleteTextures(volume);
            }
        });
    }

    @Test
    void effectiveProgramFollowsTheCommittedFfpVariant() {
        isolated(() -> {
            bindDrawArrays();
            GLSMPrograms.glUseProgram(programA);
            GLSMPrograms.glUseProgram(0);
            final GLContextState glCtx = GLStateManager.ctx();
            assertEquals(programA, glCtx.effectiveProgram, "glUseProgram(0) leaves the user program bound until an FFP draw");
            final int before = glCtx.generations[GEN_SHADER];
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertNotEquals(programA, glCtx.effectiveProgram, "the FFP draw committed a variant");
            assertEquals(driverInteger(GL20.GL_CURRENT_PROGRAM), glCtx.effectiveProgram, "the effective program is the one the driver draws with");
            assertEquals(0, GLSMPrograms.getActiveProgram(), "the user-visible program stays 0");
            assertEquals(before + 1, glCtx.generations[GEN_SHADER], "committing the variant bumps the shader generation once");
        });
    }

    @Test
    void clientArrayDrawRecordsTheUploadedAttribSource() {
        isolated(() -> {
            final FloatBuffer vertices = BufferUtils.createFloatBuffer(9);
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMVertexInput.glVertexPointer(3, 0, vertices);
            GLSMVertexInput.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            final GLContextState glCtx = GLStateManager.ctx();
            final VAOManager vaos = glCtx.vaos;
            final int before = glCtx.generations[GEN_VERTEX_INPUT];
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertNotEquals(before, glCtx.generations[GEN_VERTEX_INPUT], "the upload moved the vertex input generation");
            assertEquals(0, vaos.attrib(POSITION_LOC).vboId, "the user pointer stays client-side");
            assertEquals(0, vaos.attribVBO(POSITION_LOC), "the user-visible attrib source stays the client array");
            assertNotEquals(0, vaos.effectiveBuffer(POSITION_LOC), "the effective source is the upload buffer");
            assertEquals(driverAttrib(POSITION_LOC, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING), vaos.effectiveBuffer(POSITION_LOC), "the effective buffer is the one the driver reads");
            assertEquals(0L, vaos.effectiveOffset(POSITION_LOC), "a single client array uploads at offset 0");
            GLSMVertexInput.glDisableClientState(GL11.GL_VERTEX_ARRAY);
        });
    }

    private static int driverAttrib(int index, int pname) {
        final IntBuffer out = BufferUtils.createIntBuffer(16);
        GL20.glGetVertexAttrib(index, pname, out);
        return out.get(0);
    }

    @Test
    void materialBumpsOnlyOnChange() {
        GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT, floats(0.1F, 0.2F, 0.3F, 0.4F));
        final int gen = GLSMLighting.getLightingGeneration();

        GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT, floats(0.1F, 0.2F, 0.3F, 0.4F));
        assertEquals(gen, GLSMLighting.getLightingGeneration(), "identical material must not bump lightingGeneration");

        GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT, floats(0.9F, 0.2F, 0.3F, 0.4F));
        assertEquals(gen + 1, GLSMLighting.getLightingGeneration(), "changed material must bump lightingGeneration once");
    }

    @Test
    void lightModelBumpsOnlyOnChange() {
        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.5F, 0.5F, 0.5F, 1.0F));
        final int gen = GLSMLighting.getLightingGeneration();

        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.5F, 0.5F, 0.5F, 1.0F));
        assertEquals(gen, GLSMLighting.getLightingGeneration(), "identical light model ambient must not bump");
    }

    @Test
    void lightColorBumpsOnlyOnChange() {
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_DIFFUSE, floats(0.25F, 0.5F, 0.75F, 1.0F));
        final int gen = GLSMLighting.getLightingGeneration();

        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_DIFFUSE, floats(0.25F, 0.5F, 0.75F, 1.0F));
        assertEquals(gen, GLSMLighting.getLightingGeneration(), "identical light diffuse must not bump");
    }

    @Test
    void lightPositionDirtySkipsUnderSameModelview() {
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glTranslatef(1.0F, 2.0F, 3.0F);

        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(0.1F, 0.2F, 0.3F, 1.0F));
        final int gen = GLSMLighting.getLightingGeneration();

        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(0.1F, 0.2F, 0.3F, 1.0F));
        assertEquals(gen, GLSMLighting.getLightingGeneration(), "same position under same modelview must not bump");

        GLSMMatrices.glTranslatef(5.0F, 0.0F, 0.0F);
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(0.1F, 0.2F, 0.3F, 1.0F));
        assertEquals(gen + 1, GLSMLighting.getLightingGeneration(), "same raw position under changed modelview must bump");

        GLSMMatrices.glPopMatrix();
    }

    @Test
    void translationDoesNotBumpLinearGeneration() {
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();

        final int mv = GLSMMatrices.getMvGeneration();
        final int lin = GLSMMatrices.getMvLinearGeneration();

        GLSMMatrices.glTranslatef(1.0F, 2.0F, 3.0F);
        assertEquals(mv + 1, GLSMMatrices.getMvGeneration(), "translate must bump mvGeneration");
        assertEquals(lin, GLSMMatrices.getMvLinearGeneration(), "translate must NOT bump mvLinearGeneration");

        GLSMMatrices.glRotatef(30.0F, 0.0F, 1.0F, 0.0F);
        assertEquals(mv + 2, GLSMMatrices.getMvGeneration(), "rotate must bump mvGeneration");
        assertEquals(lin + 1, GLSMMatrices.getMvLinearGeneration(), "rotate must bump mvLinearGeneration");

        GLSMMatrices.glScalef(2.0F, 2.0F, 2.0F);
        assertEquals(lin + 2, GLSMMatrices.getMvLinearGeneration(), "scale must bump mvLinearGeneration");

        GLSMMatrices.glPopMatrix();
    }

    @Test
    void fogBumpsOnlyOnChange() {
        GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.5F);
        final int gen = GLStateManager.getFragmentGeneration();

        GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.5F);
        assertEquals(gen, GLStateManager.getFragmentGeneration(), "identical fog density must not bump fragmentGeneration");

        GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.7F);
        assertEquals(gen + 1, GLStateManager.getFragmentGeneration(), "changed fog density must bump fragmentGeneration");
    }

    @Test
    void spotDirectionDirtySkipsUnderTranslationOnly() {
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();

        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPOT_DIRECTION, floats(0.0F, 0.0F, -1.0F));
        final int gen = GLSMLighting.getLightingGeneration();

        GLSMMatrices.glTranslatef(5.0F, 0.0F, 0.0F);
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPOT_DIRECTION, floats(0.0F, 0.0F, -1.0F));
        assertEquals(gen, GLSMLighting.getLightingGeneration(), "spot direction under translation-only must not bump");

        GLSMMatrices.glRotatef(90.0F, 0.0F, 1.0F, 0.0F);
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPOT_DIRECTION, floats(0.0F, 0.0F, -1.0F));
        assertEquals(gen + 1, GLSMLighting.getLightingGeneration(), "same raw spot direction under changed 3x3 must bump");

        GLSMMatrices.glPopMatrix();
    }

    @Test
    void colorMaterialFreezesLastColorOnDisable() {
        GLSMLighting.glColorMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT_AND_DIFFUSE);
        GLSMCurrentAttribs.glColor4f(1.0F, 0.0F, 0.0F, 1.0F); // enable-time color
        GLSMLighting.enableColorMaterial();
        GLSMCurrentAttribs.glColor4f(0.0F, 0.0F, 1.0F, 1.0F); // last color while enabled
        GLSMLighting.disableColorMaterial();

        final Vector4f diffuse = GLSMLighting.getFrontMaterial().diffuse;
        assertEquals(0.0F, diffuse.x, "diffuse must freeze at last color (blue), not enable-time red");
        assertEquals(0.0F, diffuse.y, "green channel must be 0");
        assertEquals(1.0F, diffuse.z, "blue channel must be 1");
    }
}
