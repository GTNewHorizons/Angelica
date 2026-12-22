package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.SIZE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlShaderObjectTest {

    private static final String GREEN_FRAGMENT = """
        #version 330 core
        out vec4 color;
        void main() { color = vec4(0.0, 1.0, 0.0, 1.0); }
        """;

    private static final String RED_FRAGMENT = """
        #version 330 core
        out vec4 color;
        void main() { color = vec4(1.0, 0.0, 0.0, 1.0); }
        """;

    private final IntLinkedOpenHashSet shaders = new IntLinkedOpenHashSet();
    private final IntLinkedOpenHashSet programs = new IntLinkedOpenHashSet();

    @AfterEach
    void tearDown() {
        GLSMPrograms.glUseProgram(0);
        programs.forEach(GLSMPrograms::glDeleteProgram);
        shaders.forEach(GLSMPrograms::glDeleteShader);
    }

    private int shader(int type, String source) {
        final int shader = GlTestSupport.compile(type, source);
        shaders.add(shader);
        return shader;
    }

    private int link(int... attached) {
        final int program = GlTestSupport.linkKeeping(attached);
        programs.add(program);
        return program;
    }

    private static void drawFullscreen(int program) {
        final int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
        }
    }

    private static void assertCenterGreen(String label) {
        final int[] pixels = GlsmSdlHeadlessRig.readTarget();
        GlsmSdlHeadlessRig.assertPixel(pixels, SIZE, SIZE / 2, SIZE / 2, GlsmSdlHeadlessRig.GREEN, label);
    }

    @Test
    void detachedAndDeletedShadersAreGoneWhileTheProgramDraws() {
        final int vertex = shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX);
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT);
        final int program = link(vertex, fragment);
        GLSMPrograms.glDetachShader(program, vertex);
        GLSMPrograms.glDetachShader(program, fragment);
        GLSMPrograms.glDeleteShader(vertex);
        GLSMPrograms.glDeleteShader(fragment);

        drawFullscreen(program);
        assertCenterGreen("draw after detach and delete");
        assertFalse(GLSMPrograms.glIsShader(vertex), "detached and deleted vertex shader still exists");
        assertFalse(GLSMPrograms.glIsShader(fragment), "detached and deleted fragment shader still exists");
    }

    @Test
    void attachedShadersDropADetachedShader() {
        final int vertex = shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX);
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT);
        final int program = link(vertex, fragment);
        GLSMPrograms.glDetachShader(program, fragment);

        assertEquals(1, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS), "GL_ATTACHED_SHADERS after detaching one of two");
        final IntBuffer count = BufferUtils.createIntBuffer(1);
        final IntBuffer names = BufferUtils.createIntBuffer(2);
        GLSMPrograms.glGetAttachedShaders(program, count, names);
        assertEquals(1, count.get(0), "glGetAttachedShaders count");
        assertEquals(vertex, names.get(0), "glGetAttachedShaders name");
    }

    @Test
    void deleteObjectOnAProgramLeavesShadersAlone() {
        final int shader = shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT);
        final int program = GLSMPrograms.glCreateProgram();
        programs.add(program);

        GLSMPrograms.glDeleteObjectARB(program);

        assertFalse(GLSMPrograms.glIsProgram(program), "the program survived glDeleteObjectARB");
        assertTrue(GLSMPrograms.glIsShader(shader), "glDeleteObjectARB on a program deleted a shader");
    }

    @Test
    void activeUniformsFollowARelink() {
        final int one = shader(GL20.GL_FRAGMENT_SHADER, """
            #version 330 core
            uniform vec4 first;
            out vec4 color;
            void main() { color = first; }
            """);
        final int program = link(shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX), one);
        assertEquals(1, GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS), "first link");

        GLSMPrograms.glDetachShader(program, one);
        GLSMPrograms.glAttachShader(program, shader(GL20.GL_FRAGMENT_SHADER, """
            #version 330 core
            uniform vec4 first;
            uniform vec4 second;
            out vec4 color;
            void main() { color = first + second; }
            """));
        GLSMPrograms.glLinkProgram(program);

        assertEquals(2, GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS), "after the relink");
    }

    @Test
    void linkIgnoresSourceThatWasNotCompiled() {
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT);
        GLSMPrograms.glShaderSource(fragment, RED_FRAGMENT);
        final int program = link(shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX), fragment);
        GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);

        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        GLSMBlend.glLogicOp(GL11.GL_OR);
        try {
            drawFullscreen(program);
        } finally {
            GLSMBlend.glLogicOp(GL11.GL_COPY);
            GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
        }

        assertCenterGreen("logic op variant built from the compiled source");
    }

    @Test
    void shaderSourceReturnsTheOriginalText() {
        final String source = """
            #version 330 core
            #define TINT vec4(1.0)
            out vec4 color;
            void main() { color = TINT; } // trailing comment
            """;
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, source);

        assertEquals(source, GLSMPrograms.glGetShaderSource(fragment, 65536));
    }

    @ParameterizedTest
    @CsvSource({"120, 330", "420 compatibility, 420"})
    void legacySourceKeepsItsVersionFrom330(String declared, String expected) {
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, "#version " + declared + "\nvarying vec4 v;\nuniform sampler2D sampler;\nvoid main() { gl_FragColor = texture2D(sampler, v.xy); }\n");

        final String source = GLSMPrograms.glGetShaderSource(fragment, 65536);
        assertTrue(source.startsWith("#version " + expected + " core\n"), source);
    }

    @Test
    void fragmentOnlyProgramDraws() {
        final int program = link(shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT));
        GLSMPrograms.glUseProgram(program);
        GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);

        assertCenterGreen("fragment-only program");
    }

    @Test
    void depthIsRemappedWhenTheVertexShaderReturnsEarly() {
        final int vertex = shader(GL20.GL_VERTEX_SHADER, """
            #version 330 core
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                if (gl_VertexID < 3) return;
                gl_Position = vec4(0.0);
            }
            """);
        final int program = link(vertex, shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT));
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER);
        try {
            drawFullscreen(program);
        } finally {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
        }

        assertCenterGreen("depth 0.5 against 0.25");
    }

    @Test
    void ownVertexShaderReplacesTheGeneratedOneOnRelink() {
        final int program = link(shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT));
        assertEquals(1, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS), "only the application's shader is attached");

        GLSMPrograms.glAttachShader(program, shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX));
        GLSMPrograms.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GLSMPrograms.glGetProgramInfoLog(program, 4096));

        drawFullscreen(program);
        assertCenterGreen("relinked with an own vertex shader");
    }

    @Test
    void deleteStatusReportsFlaggedObjects() {
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT);
        final int program = link(shader(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX), fragment);
        GLSMPrograms.glUseProgram(program);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetShaderi(fragment, GL20.GL_DELETE_STATUS), "attached shader");
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_DELETE_STATUS), "program in use");

        GLSMPrograms.glDeleteShader(fragment);
        GLSMPrograms.glDeleteProgram(program);

        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetShaderi(fragment, GL20.GL_DELETE_STATUS), "deleted while attached");
        assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_DELETE_STATUS), "deleted while in use");

        GLSMPrograms.glUseProgram(link(shader(GL20.GL_FRAGMENT_SHADER, GREEN_FRAGMENT)));
        assertFalse(GLSMPrograms.glIsProgram(program), "flagged program outlived its last use");
        assertFalse(GLSMPrograms.glIsShader(fragment), "flagged shader outlived its program");
    }
}
