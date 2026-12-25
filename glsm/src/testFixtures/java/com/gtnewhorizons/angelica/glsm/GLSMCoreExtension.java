package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import com.gtnewhorizons.angelica.glsm.suite.GlBackend;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Need;
import com.gtnewhorizons.angelica.glsm.suite.KnownFailures;
import com.gtnewhorizons.angelica.glsm.suite.OpenGlKnownFailures;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.ContextAttribs;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.PixelFormat;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.extension.ExtensionContext.Namespace.GLOBAL;

/**
 * 3.3 core forward-compatible context. FFP emulation stays enabled, so per-test isolation only deactivates it.
 */
public class GLSMCoreExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, ExtensionContext.Store.CloseableResource {

    private static boolean started = false;
    private static Throwable startFailure;

    private static KnownFailures knownFailures;

    private static final GlBackend BACKEND = new GlBackend() {
        @Override
        public void nextFrame() {
            // Legitimate no-op: OpenGL has no frames, and a swap leaves framebuffer 0 undefined.
        }

        @Override
        public int[] window() {
            return new int[] {Display.getWidth(), Display.getHeight()};
        }

        @Override
        public boolean has(Need need) {
            return switch (need) {
                case BUFFER_STORAGE -> RenderSystem.supportsBufferStorage();
                case CLEAR_TEXTURE -> RenderSystem.supportsClearTexture();
                case COMPUTE -> RenderSystem.supportsCompute();
                case CLIP_DISTANCES, FORMATLESS_STORES, GEOMETRY, SAMPLE_COUNTS -> true;
                case GL_43 -> GLStateManager.capabilities.OpenGL43;
                case GL_45 -> GLStateManager.capabilities.OpenGL45;
                case GLSL_460 -> RenderSystem.getMaxGlslVersion() >= 460;
                case MULTI_DRAW_INDIRECT -> RenderSystem.supportsMultiDrawIndirect();
                case SSBO -> RenderSystem.supportsSSBO();
                case TESSELLATED_POINTS, TESSELLATION -> RenderSystem.supportsTesselation();
                case VERTEX_LAYER -> RenderSystem.hasExtension("GL_ARB_shader_viewport_layer_array");
                case TIMESTAMPS -> GLSMQueries.glGetInteger64(GL33.GL_TIMESTAMP) != 0L;
            };
        }

        @Override
        public KnownFailures knownFailures() {
            return knownFailures;
        }
    };

    @Override
    public void beforeAll(ExtensionContext context) throws LWJGLException {
        GlsmRedirectAgent.requireInstalled();
        if (startFailure != null) {
            throw new IllegalStateException("GLSMCoreExtension context setup failed earlier in this JVM", startFailure);
        }
        if (started) return;
        try {
            Display.setDisplayModeAndFullscreen(new DisplayMode(800, 600));
            Display.setResizable(false);
            Display.setFullscreen(false);
            Display.create(
                new PixelFormat().withDepthBits(24).withStencilBits(8),
                new ContextAttribs(3, 3).withProfileCore(true).withForwardCompatible(true));

            GLSMExtension.setMainThread(Thread.currentThread());
            final Thread contextThread = Thread.currentThread();
            GLStateManager.initialize(GLSMInitConfig.builder()
                .displaySize(800, 600)
                .directDrawer(tessellator -> {
                    if (Thread.currentThread() == contextThread) TessellatorStreamingDrawer.drawDirect(tessellator);
                })
                .enableDSA(false)
                .build());
            GLStateManager.setRunningSplash(false);
            GLStateManager.markSplashComplete("test");

            GLSMExtension.glVendor = GL11.glGetString(GL11.GL_VENDOR);
            GLSMExtension.glRenderer = GL11.glGetString(GL11.GL_RENDERER);
            GLSMExtension.glVersion = GL11.glGetString(GL11.GL_VERSION);
            knownFailures = OpenGlKnownFailures.of(GLSMExtension.glVendor, GLSMExtension.glRenderer, GLSMExtension.glVersion);
            System.out.println("OpenGL Vendor: " + GLSMExtension.glVendor);
            System.out.println("OpenGL Renderer: " + GLSMExtension.glRenderer);
            System.out.println("OpenGL Version: " + GLSMExtension.glVersion);

            final int profileMask = GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK);
            if ((profileMask & GL32.GL_CONTEXT_CORE_PROFILE_BIT) == 0) {
                throw new IllegalStateException("Expected a GL core context, got profile mask 0x" + Integer.toHexString(profileMask) + " (" + GLSMExtension.glVersion + ")");
            }
            GlSuite.setBackend(BACKEND);
            context.getRoot().getStore(GLOBAL).put("GLSMCoreExtension", this);
            started = true;
        } catch (LWJGLException | RuntimeException | Error e) {
            startFailure = e;
            throw e;
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        GlState.closeLeaks();
        GlState.reset();
        while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
        GLStateManager.primaryContext().errorValue = GL11.GL_NO_ERROR;
        // Suites keep what GlState.reset() activates under program 0, as the game does; the other tests activate it themselves.
        if (!GlSuite.class.isAssignableFrom(context.getRequiredTestClass())) ShaderManager.getInstance().deactivate();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        final int error = GL11.glGetError();
        while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
        final List<String> leaks = GlState.closeLeaks();
        GlsmRedirectAgent.assertNoFailures();
        assertEquals(GL11.GL_NO_ERROR, error, () -> "GL Error: 0x" + Integer.toHexString(error));
        assertTrue(leaks.isEmpty(), () -> "the test left " + leaks);
    }

    @Override
    public void close() {
        if (Display.isCreated()) Display.destroy();
    }
}
