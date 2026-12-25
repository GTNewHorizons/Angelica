package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTexEnvGen;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import org.lwjgl.opengl.Display;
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
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static org.junit.jupiter.api.Assertions.assertEquals;

public final class GlState {

    private static final int[] PIXEL_STORE_ZERO = {
        GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS, GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_UNPACK_SKIP_IMAGES,
        GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
        GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES, GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
    };

    private static final int[] DISABLED = {
        GL11.GL_SCISSOR_TEST, GL11.GL_ALPHA_TEST, GL11.GL_FOG, GL11.GL_LIGHTING, GL11.GL_COLOR_MATERIAL, GL12.GL_RESCALE_NORMAL, GL11.GL_NORMALIZE,
        GL11.GL_DEPTH_TEST, GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_STENCIL_TEST, GL11.GL_LINE_SMOOTH, GL20.GL_VERTEX_PROGRAM_POINT_SIZE,
        GL30.GL_RASTERIZER_DISCARD, GL32.GL_DEPTH_CLAMP, GL11.GL_COLOR_LOGIC_OP, GL30.GL_FRAMEBUFFER_SRGB, GL13.GL_SAMPLE_COVERAGE,
        GL32.GL_SAMPLE_MASK, GL11.GL_POLYGON_OFFSET_FILL, GL11.GL_POLYGON_OFFSET_LINE, GL11.GL_POLYGON_OFFSET_POINT,
        GL31.GL_PRIMITIVE_RESTART, GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX, GL11.GL_LINE_STIPPLE, GL13.GL_SAMPLE_ALPHA_TO_COVERAGE,
        GL13.GL_SAMPLE_ALPHA_TO_ONE, GL40.GL_SAMPLE_SHADING,
    };

    private static final int[][] TEXTURE_BINDINGS = {
        {GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_BINDING_1D}, {GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BINDING_2D},
        {GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_BINDING_3D}, {GL13.GL_TEXTURE_CUBE_MAP, GL13.GL_TEXTURE_BINDING_CUBE_MAP},
        {GL30.GL_TEXTURE_2D_ARRAY, GL30.GL_TEXTURE_BINDING_2D_ARRAY}, {GL31.GL_TEXTURE_BUFFER, GL31.GL_TEXTURE_BINDING_BUFFER},
        {GL32.GL_TEXTURE_2D_MULTISAMPLE, GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE},
    };

    private static final int[][] BUFFER_BINDINGS = {
        {GL15.GL_ARRAY_BUFFER, GL15.GL_ARRAY_BUFFER_BINDING}, {GL21.GL_PIXEL_PACK_BUFFER, GL21.GL_PIXEL_PACK_BUFFER_BINDING},
        {GL21.GL_PIXEL_UNPACK_BUFFER, GL21.GL_PIXEL_UNPACK_BUFFER_BINDING}, {GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING},
        {GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING}, {GL42.GL_ATOMIC_COUNTER_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING},
        {GL40.GL_DRAW_INDIRECT_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER_BINDING}, {GL43.GL_DISPATCH_INDIRECT_BUFFER, GL43.GL_DISPATCH_INDIRECT_BUFFER_BINDING},
        // The query of this binding has the value of the target.
        {GL31.GL_TEXTURE_BUFFER, GL31.GL_TEXTURE_BUFFER},
        {GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_READ_BUFFER_BINDING}, {GL31.GL_COPY_WRITE_BUFFER, GL31.GL_COPY_WRITE_BUFFER_BINDING},
    };

    private static final int[][] INDEXED_BINDINGS = {
        {GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS},
        {GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS},
        {GL42.GL_ATOMIC_COUNTER_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS},
    };

    private GlState() {}

    public static int takeError() {
        final int first = GLSMQueries.glGetError();
        for (int error = first; error != GL11.GL_NO_ERROR; ) error = GLSMQueries.glGetError();
        return first;
    }

    public static void assertError(int expected, Runnable call, String what) {
        call.run();
        assertEquals("0x" + Integer.toHexString(expected), "0x" + Integer.toHexString(takeError()), what);
    }

    static void recover() {
        closeLeaks();
        takeError();
    }

    public static List<String> closeLeaks() {
        final List<String> leaks = new ArrayList<>();
        if (GLStateManager.ctx() != GLStateManager.primaryContext()) {
            leaks.add("another context current");
            try {
                GLStateManager.makeCurrent(Display.getDrawable());
            } catch (Exception e) {
                throw new AssertionError("cannot return to the display context", e);
            }
        }
        if (DisplayListManager.isRecording()) {
            leaks.add("a display list open");
            DisplayListManager.abortCompilation();
        }
        if (ImmediateModeRecorder.isDrawing()) {
            leaks.add("glBegin open");
            ImmediateModeRecorder.discardPrimitive();
        }
        while (GLSMQueries.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH) > 0) {
            leaks.add("an attribute push");
            GLSMAttribStack.glPopAttrib();
        }
        while (GLSMQueries.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH) > 0) {
            leaks.add("a client attribute push");
            GLSMAttribStack.glPopClientAttrib();
        }
        closeMatrixStack(GL11.GL_MODELVIEW, GL11.GL_MODELVIEW_STACK_DEPTH, leaks);
        closeMatrixStack(GL11.GL_PROJECTION, GL11.GL_PROJECTION_STACK_DEPTH, leaks);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        closeMatrixStack(GL11.GL_TEXTURE, GL11.GL_TEXTURE_STACK_DEPTH, leaks);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        if (!ShaderManager.isEnabled()) {
            leaks.add("the fixed-function pipeline disabled");
            ShaderManager.enable();
        }
        return leaks;
    }

    private static void closeMatrixStack(int mode, int depth, List<String> leaks) {
        GLSMMatrices.glMatrixMode(mode);
        while (GLSMQueries.glGetInteger(depth) > 1) {
            leaks.add("a matrix push in mode 0x" + Integer.toHexString(mode));
            GLSMMatrices.glPopMatrix();
        }
    }

    public static void reset() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(0);
        buffers();
        framebuffers();
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        for (int pname : PIXEL_STORE_ZERO) GLSMTextures.glPixelStorei(pname, 0);
        textures();
        for (int cap : DISABLED) GLSMEnable.glDisable(cap);
        GLSMEnable.glEnable(GL13.GL_MULTISAMPLE);
        for (int i = 0; i < GLStateManager.MAX_CLIP_PLANES; i++) GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0 + i);
        fragmentOps();
        rasterizer();
        fixedFunction();
        vertexInput();
        matrices();
    }

    private static void buffers() {
        for (int[] b : BUFFER_BINDINGS) {
            if (GLSMQueries.glGetInteger(b[1]) != 0) GLSMBuffers.glBindBuffer(b[0], 0);
        }
        for (int[] b : INDEXED_BINDINGS) {
            if (b[0] != GL31.GL_UNIFORM_BUFFER && !RenderSystem.supportsSSBO()) continue;
            for (int i = 0, n = GLSMQueries.glGetInteger(b[2]); i < n; i++) {
                if (GLSMQueries.glGetInteger(b[1], i) != 0) GLSMBuffers.glBindBufferBase(b[0], i, 0);
            }
        }
    }

    private static void framebuffers() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        if (GLSMQueries.glGetInteger(GL11.GL_DRAW_BUFFER) != GL11.GL_BACK) GLSMFramebuffer.glDrawBuffer(GL11.GL_BACK);
        if (GLSMQueries.glGetInteger(GL11.GL_READ_BUFFER) != GL11.GL_BACK) GLSMFramebuffer.glReadBuffer(GL11.GL_BACK);
        if (GLSMQueries.glGetInteger(GL30.GL_RENDERBUFFER_BINDING) != 0) GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
    }

    private static void textures() {
        for (int unit = GLSMQueries.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1; unit >= 0; unit--) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            for (int[] b : TEXTURE_BINDINGS) {
                if (GLSMQueries.glGetInteger(b[1]) != 0) GLSMTextures.glBindTexture(b[0], 0);
            }
            if (GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING) != 0) GLSMTextures.glBindSampler(unit, 0);
        }
        if (!RenderSystem.supportsImageLoadStore()) return;
        for (int unit = 0, n = GLSMQueries.glGetInteger(GL42.GL_MAX_IMAGE_UNITS); unit < n; unit++) {
            if (GLSMQueries.glGetInteger(GL42.GL_IMAGE_BINDING_NAME, unit) != 0) {
                GLSMTextures.glBindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            }
        }
    }

    private static void fragmentOps() {
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        GLSMBlend.glBlendColor(0.0f, 0.0f, 0.0f, 0.0f);
        GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        GLSMBlend.glLogicOp(GL11.GL_COPY);
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.0f);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
        GLSMDepthStencilAlpha.glStencilMask(0xFF);
        GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFF);
        GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        GLSMDepthStencilAlpha.glClearStencil(0);
        GLSMRasterizer.glSampleMaski(0, -1);
        GLSMRasterizer.glSampleCoverage(1.0f, false);
        GLSMRasterizer.glMinSampleShading(0.0f);
    }

    private static void rasterizer() {
        final int[] window = GlSuite.backend().window();
        GLSMRasterizer.glViewport(0, 0, window[0], window[1]);
        GLSMRasterizer.glScissor(0, 0, window[0], window[1]);
        GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        GLSMRasterizer.glPolygonOffset(0.0f, 0.0f);
        GLSMRasterizer.glLineWidth(1.0f);
        GLSMRasterizer.glPointSize(1.0f);
        GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, GL20.GL_UPPER_LEFT);
        GLSMRasterizer.glCullFace(GL11.GL_BACK);
        GLSMRasterizer.glFrontFace(GL11.GL_CCW);
        GLSMRasterizer.glClipControl(GL20.GL_LOWER_LEFT, GL45.GL_NEGATIVE_ONE_TO_ONE);
        GLSMRasterizer.glShadeModel(GL11.GL_SMOOTH);
        GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION);
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3);
        GLSMDraws.glPrimitiveRestartIndex(0);
    }

    private static void fixedFunction() {
        final FloatBuffer black = floats(0, 0, 0, 1);
        final FloatBuffer white = floats(1, 1, 1, 1);
        for (int i = 0; i < 8; i++) {
            final int light = GL11.GL_LIGHT0 + i;
            GLSMEnable.glDisable(light);
            GLSMLighting.glLight(light, GL11.GL_AMBIENT, black);
            GLSMLighting.glLight(light, GL11.GL_DIFFUSE, i == 0 ? white : black);
            GLSMLighting.glLight(light, GL11.GL_SPECULAR, i == 0 ? white : black);
            GLSMLighting.glLight(light, GL11.GL_POSITION, floats(0, 0, 1, 0));
            GLSMLighting.glLight(light, GL11.GL_SPOT_DIRECTION, floats(0, 0, -1, 0));
            GLSMLighting.glLightf(light, GL11.GL_SPOT_EXPONENT, 0);
            GLSMLighting.glLightf(light, GL11.GL_SPOT_CUTOFF, 180);
            GLSMLighting.glLightf(light, GL11.GL_CONSTANT_ATTENUATION, 1);
            GLSMLighting.glLightf(light, GL11.GL_LINEAR_ATTENUATION, 0);
            GLSMLighting.glLightf(light, GL11.GL_QUADRATIC_ATTENUATION, 0);
        }
        GLSMLighting.glMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT, floats(0.2f, 0.2f, 0.2f, 1));
        GLSMLighting.glMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_DIFFUSE, floats(0.8f, 0.8f, 0.8f, 1));
        GLSMLighting.glMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_SPECULAR, black);
        GLSMLighting.glMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_EMISSION, black);
        GLSMLighting.glMaterialf(GL11.GL_FRONT_AND_BACK, GL11.GL_SHININESS, 0);
        GLSMLighting.glColorMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT_AND_DIFFUSE);
        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.2f, 0.2f, 0.2f, 1));
        GLSMLighting.glLightModeli(GL11.GL_LIGHT_MODEL_LOCAL_VIEWER, 0);
        GLSMLighting.glLightModeli(GL11.GL_LIGHT_MODEL_TWO_SIDE, 0);
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_EXP);
        GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 1);
        GLSMFog.glFogf(GL11.GL_FOG_START, 0);
        GLSMFog.glFogf(GL11.GL_FOG_END, 1);
        GLSMFog.glFog(GL11.GL_FOG_COLOR, floats(0, 0, 0, 0));
        for (int unit = 1; unit >= 0; unit--) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
            for (int gen = GL11.GL_TEXTURE_GEN_S; gen <= GL11.GL_TEXTURE_GEN_Q; gen++) GLSMEnable.glDisable(gen);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, floats(0, 0, 0, 0));
        }
        GLSMCurrentAttribs.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
        GLSMCurrentAttribs.glNormal3f(0.0f, 0.0f, 1.0f);
        GLSMCurrentAttribs.glSecondaryColor3f(0.0f, 0.0f, 0.0f);
    }

    private static void vertexInput() {
        for (int i = 0, n = GLSMQueries.glGetInteger(GL20.GL_MAX_VERTEX_ATTRIBS); i < n; i++) {
            GLSMVertexInput.glDisableVertexAttribArray(i);
            if (i > 0) GLSMCurrentAttribs.glVertexAttrib4f(i, 0, 0, 0, 1);
        }
        GLSMVertexInput.glDisableClientState(GL11.GL_VERTEX_ARRAY);
        GLSMVertexInput.glDisableClientState(GL11.GL_NORMAL_ARRAY);
        GLSMVertexInput.glDisableClientState(GL11.GL_COLOR_ARRAY);
        GLSMVertexInput.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
    }

    private static void matrices() {
        for (int unit = 1; unit >= 0; unit--) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
            GLSMMatrices.glLoadIdentity();
        }
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
    }
}
