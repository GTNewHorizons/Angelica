package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.testutil.ClipTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("gles")
@DisabledOnOs(OS.MAC)
class GlesSmokeTest {

    private static final int SIZE = 64;
    private static int fbo;

    @BeforeAll
    static void boot() {
        Configuration.OPENGL_EXPLICIT_INIT.set(true);
        assertTrue(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO), () -> "SDL_Init failed: " + SDLError.SDL_GetError());
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_CONTEXT_PROFILE_ES);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, 3);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION, 2);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_DEPTH_SIZE, 24);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_STENCIL_SIZE, 8);
        final long window = SDLVideo.SDL_CreateWindow("glesSmoke", SIZE, SIZE, SDLVideo.SDL_WINDOW_OPENGL | SDLVideo.SDL_WINDOW_HIDDEN);
        assertNotEquals(0L, window, () -> "SDL_CreateWindow failed: " + SDLError.SDL_GetError());
        final long context = SDLVideo.SDL_GL_CreateContext(window);
        assertNotEquals(0L, context, () -> "SDL_GL_CreateContext failed: " + SDLError.SDL_GetError());
        assertTrue(SDLVideo.SDL_GL_MakeCurrent(window, context), () -> "SDL_GL_MakeCurrent failed: " + SDLError.SDL_GetError());

        GL.create(SDLVideo::SDL_GL_GetProcAddress);
        GL.createCapabilities();
        // LWJGL's GL_CONTEXT_PROFILE_MASK probe in createCapabilities leaves INVALID_ENUM on an ES context.
        while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {}

        final String version = GL11C.glGetString(GL11C.GL_VERSION);
        assertTrue(version != null && version.startsWith("OpenGL ES 3."), () -> "not an ES 3.x context: " + version);
        assertTrue(BackendManager.RENDER_BACKEND instanceof Lwjgl3GLRenderBackend, () -> "selected backend is " + BackendManager.RENDER_BACKEND.getName());

        GLStateManager.initialize(GLSMInitConfig.builder().displaySize(SIZE, SIZE).build());
        GLStateManager.setRunningSplash(false);
        GLStateManager.markSplashComplete("glesSmoke");

        assertTrue(RenderSystem.isGLES());
        assertTrue(RenderSystem.supportsSamplerObjects());
        fbo = createTarget();
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @Test
    void samplerLifecycle() {
        final int sampler = RenderSystem.genSampler();
        assertNotEquals(0, sampler);
        RenderSystem.samplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        RenderSystem.samplerParameterf(sampler, GL12C.GL_TEXTURE_MAX_LOD, 4.0f);
        RenderSystem.bindSamplerToUnit(0, sampler);
        assertEquals(sampler, GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING));
        assertTrue(BackendManager.RENDER_BACKEND.isSampler(sampler));

        RenderSystem.destroySampler(sampler);
        assertFalse(BackendManager.RENDER_BACKEND.isSampler(sampler));
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @Test
    void vertexAttribDivisor() {
        final int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribDivisor(5, 1);
        assertEquals(1, GL20C.glGetVertexAttribi(5, GL33C.GL_VERTEX_ATTRIB_ARRAY_DIVISOR));
        GLSMVertexInput.glBindVertexArray(0);
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @Test
    void ffpQuadRenders() {
        bindClearedTarget();
        GLSMDraws.glBegin(GL11C.GL_QUADS);
        GLSMCurrentAttribs.glColor4f(0.0f, 1.0f, 0.0f, 1.0f);
        GLSMDraws.glVertex3f(-1.0f, -1.0f, 0.0f);
        GLSMDraws.glVertex3f(1.0f, -1.0f, 0.0f);
        GLSMDraws.glVertex3f(1.0f, 1.0f, 0.0f);
        GLSMDraws.glVertex3f(-1.0f, 1.0f, 0.0f);
        GLSMDraws.glEnd();

        assertEquals(0xFF00FF00, readCenterPixel());
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @Test
    void ffpTexturedQuadRenders() {
        final int texel = 0xFF2060A0;
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        final IntBuffer pixels = MemoryUtil.memAllocInt(16);
        try {
            for (int i = 0; i < 16; i++) pixels.put(i, texel);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, 4, 4, 0, GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
        } finally {
            MemoryUtil.memFree(pixels);
        }

        bindClearedTarget();
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GLSMEnable.glEnable(GL11C.GL_TEXTURE_2D);
        GLSMDraws.glBegin(GL11C.GL_QUADS);
        GLSMCurrentAttribs.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
        GLSMCurrentAttribs.glTexCoord2f(0.0f, 0.0f);
        GLSMDraws.glVertex3f(-1.0f, -1.0f, 0.0f);
        GLSMCurrentAttribs.glTexCoord2f(1.0f, 0.0f);
        GLSMDraws.glVertex3f(1.0f, -1.0f, 0.0f);
        GLSMCurrentAttribs.glTexCoord2f(1.0f, 1.0f);
        GLSMDraws.glVertex3f(1.0f, 1.0f, 0.0f);
        GLSMCurrentAttribs.glTexCoord2f(0.0f, 1.0f);
        GLSMDraws.glVertex3f(-1.0f, 1.0f, 0.0f);
        GLSMDraws.glEnd();
        GLSMEnable.glDisable(GL11C.GL_TEXTURE_2D);

        assertEquals(texel, readCenterPixel());
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @ParameterizedTest(name = "emulated={0}")
    @ValueSource(booleans = {false, true})
    void clipPlaneKeepsOnlyTheEnabledHalfSpace(boolean emulated) {
        try (var ignored = ClipTestSupport.emulation(emulated)) {
            try {
                bindClearedTarget();
                ClipTestSupport.setPlane(1, 0.0, 0.0, 0.0, -1.0);
                ClipTestSupport.setPlane(0, 1.0, 0.0, 0.0, 0.0);
                GLSMEnable.glEnable(GL30C.GL_CLIP_DISTANCE0);
                GLSMDraws.glBegin(GL11C.GL_QUADS);
                GLSMCurrentAttribs.glColor4f(0.0f, 1.0f, 0.0f, 1.0f);
                GLSMDraws.glVertex3f(-1.0f, -1.0f, 0.0f);
                GLSMDraws.glVertex3f(1.0f, -1.0f, 0.0f);
                GLSMDraws.glVertex3f(1.0f, 1.0f, 0.0f);
                GLSMDraws.glVertex3f(-1.0f, 1.0f, 0.0f);
                GLSMDraws.glEnd();

                assertEquals(0xFF000000, readPixel(SIZE / 4, SIZE / 2), "x < 0 must be clipped by plane 0");
                assertEquals(0xFF00FF00, readPixel(3 * SIZE / 4, SIZE / 2), "x >= 0 must survive; plane 1 set but not enabled must not clip");
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            } finally {
                GLSMEnable.glDisable(GL30C.GL_CLIP_DISTANCE0);
            }
        }
    }

    @Test
    void proxyTextureProbeFindsTheMaxTextureSize() {
        final int maxSize = Integer.highestOneBit(GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE));
        int found = -1;
        for (int size = maxSize * 2; size > 0 && found < 0; size >>= 1) {
            GLSMTextures.glTexImage2D(GL11C.GL_PROXY_TEXTURE_2D, 0, GL11C.GL_RGBA, size, size, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            if (GLSMTextures.glGetTexLevelParameteri(GL11C.GL_PROXY_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH) != 0) found = size;
        }
        assertEquals(maxSize, found);
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    @Test
    void unsetUniformsHaveTheirDefaults() {
        final int bound = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
        GLSMPrograms.glUseProgram(bound);
        try {
            final int program = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, """
                #version 330 core
                uniform float scale = 0.5;
                uniform vec4 tint = vec4(0.1, 0.2, 0.3, 0.4);
                uniform int count = -3;
                uniform uint mask = 7u;
                uniform bool lit = true;
                uniform bvec2 sides = bvec2(false, true);
                uniform mat2x3 basis = mat2x3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0);
                uniform float weights[3] = float[3](0.25, 0.5, 0.75);
                out vec4 color;
                void main() {
                    color = tint * scale + vec4(basis * vec2(weights[0], weights[1]), weights[2]) + vec4(float(count), float(mask), 0.0, 0.0);
                    if (lit && sides.y || sides.x) color.a = 1.0;
                }
                """);
            assertEquals(bound, BackendManager.RENDER_BACKEND.getInteger(GL20C.GL_CURRENT_PROGRAM));
            assertArrayEquals(new float[] {0.5f}, readFloats(program, "scale", 1));
            assertArrayEquals(new float[] {0.1f, 0.2f, 0.3f, 0.4f}, readFloats(program, "tint", 4));
            assertArrayEquals(new int[] {-3}, readInts(program, "count", 1));
            assertArrayEquals(new int[] {7}, readInts(program, "mask", 1));
            assertArrayEquals(new int[] {1}, readInts(program, "lit", 1));
            assertArrayEquals(new int[] {0, 1}, readInts(program, "sides", 2));
            assertArrayEquals(new float[] {1f, 2f, 3f, 4f, 5f, 6f}, readFloats(program, "basis", 6));
            assertArrayEquals(new float[] {0.25f}, readFloats(program, "weights[0]", 1));
            assertArrayEquals(new float[] {0.5f}, readFloats(program, "weights[1]", 1));
            assertArrayEquals(new float[] {0.75f}, readFloats(program, "weights[2]", 1));
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
        }
    }

    @Test
    void relinkRestoresTheDefaults() {
        final int program = GlTestSupport.linkKeeping(GlTestSupport.compile(GL20C.GL_VERTEX_SHADER, GlTestSupport.TRIVIAL_VS), GlTestSupport.compile(GL20C.GL_FRAGMENT_SHADER, scaledFragment("0.5")));
        GLSMPrograms.glUseProgram(program);
        try {
            GLSMPrograms.glUniform1f(GLSMPrograms.glGetUniformLocation(program, "scale"), 2.0f);
            assertArrayEquals(new float[] {2.0f}, readFloats(program, "scale", 1));
            GLSMPrograms.glLinkProgram(program);
            assertArrayEquals(new float[] {0.5f}, readFloats(program, "scale", 1));
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
        }
    }

    @Test
    void differentDefaultsInTwoStagesFailTheLink() {
        final int vertex = GlTestSupport.compile(GL20C.GL_VERTEX_SHADER, "#version 330 core\nuniform float scale = 1.0;\nvoid main() { gl_Position = vec4(scale); }\n");
        final int fragment = GlTestSupport.compile(GL20C.GL_FRAGMENT_SHADER, scaledFragment("2.0"));
        final int program = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glAttachShader(program, vertex);
        GLSMPrograms.glAttachShader(program, fragment);
        GLSMPrograms.glLinkProgram(program);
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20C.GL_LINK_STATUS));

        GLSMPrograms.glShaderSource(fragment, scaledFragment("1.0"));
        GLSMPrograms.glCompileShader(fragment);
        GLSMPrograms.glLinkProgram(program);
        assertEquals(1, GLSMPrograms.glGetProgrami(program, GL20C.GL_LINK_STATUS), () -> GLSMPrograms.glGetProgramInfoLog(program, 4096));
        assertArrayEquals(new float[] {1.0f}, readFloats(program, "scale", 1));
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
    }

    private static String scaledFragment(String scale) {
        return "#version 330 core\nuniform float scale = " + scale + ";\nout vec4 color;\nvoid main() { color = vec4(scale); }\n";
    }

    private static float[] readFloats(int program, String name, int count) {
        final FloatBuffer buffer = MemoryUtil.memCallocFloat(16);
        try {
            GLSMPrograms.glGetUniform(program, location(program, name), buffer);
            final float[] values = new float[count];
            buffer.get(0, values);
            return values;
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static int[] readInts(int program, String name, int count) {
        final IntBuffer buffer = MemoryUtil.memCallocInt(16);
        try {
            GLSMPrograms.glGetUniform(program, location(program, name), buffer);
            final int[] values = new int[count];
            buffer.get(0, values);
            return values;
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static int location(int program, String name) {
        final int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertNotEquals(-1, location, name);
        return location;
    }

    private static void bindClearedTarget() {
        GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, fbo);
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);
    }

    private static int readCenterPixel() {
        return readPixel(SIZE / 2, SIZE / 2);
    }

    private static int readPixel(int x, int y) {
        final ByteBuffer pixel = MemoryUtil.memAlloc(4);
        try {
            GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixel);
            return (pixel.get(3) & 0xFF) << 24 | (pixel.get(0) & 0xFF) << 16 | (pixel.get(1) & 0xFF) << 8 | pixel.get(2) & 0xFF;
        } finally {
            MemoryUtil.memFree(pixel);
        }
    }

    private static int createTarget() {
        final int color = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, color);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, SIZE, SIZE, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int depth = GLSMFramebuffer.glGenRenderbuffers();
        GLSMFramebuffer.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, depth);
        GLSMFramebuffer.glRenderbufferStorage(GL30C.GL_RENDERBUFFER, GL30C.GL_DEPTH24_STENCIL8, SIZE, SIZE);
        final int target = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target);
        GLSMFramebuffer.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, color, 0);
        GLSMFramebuffer.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT, GL30C.GL_RENDERBUFFER, depth);
        GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
        return target;
    }
}
