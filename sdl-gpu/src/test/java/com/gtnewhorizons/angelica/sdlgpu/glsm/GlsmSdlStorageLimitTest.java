package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlStorageLimitTest {

    @Test
    void limitQueriesAnswerTheProbedStorageLimit() {
        final long limit = SDLGPUGate.device().storageBufferLimit();
        assertEquals(limit / Integer.BYTES, RENDER_BACKEND.getInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE), "GL_MAX_TEXTURE_BUFFER_SIZE");
        assertEquals(limit, RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE), "GL_MAX_SHADER_STORAGE_BLOCK_SIZE");
    }

    @Test
    void aStorageBindingPastSixteenIsAccepted() {
        final int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 17, buffer);
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        assertEquals(buffer, SdlTestRig.contextState().boundSsboByIndex[17]);
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    @Test
    void tooManyStorageBuffersInOneStageFailLink() {
        final StringBuilder decls = new StringBuilder();
        final StringBuilder sum = new StringBuilder("0.0");
        storageBuffers(decls, sum, "readonly");
        final String source = "#version 430 core\n" + decls + "out vec4 fragColor;\nvoid main() { fragColor = vec4(" + sum + "); }\n";
        final int vs = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX);
        final int fs = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, source);
        assertLinkFails("fragment shader reads 9 storage buffers but SDL_GPU binds at most 8 per stage", vs, fs);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "readonly|compute shader reads 9 readonly storage buffers but SDL_GPU binds at most 8",
        "|compute shader writes 10 storage buffers but SDL_GPU binds at most 8"
    })
    void tooManyComputeStorageBuffersFailLink(String qualifier, String expected) {
        final StringBuilder decls = new StringBuilder();
        final StringBuilder sum = new StringBuilder("0.0");
        storageBuffers(decls, sum, qualifier == null ? "" : qualifier);
        final String source = "#version 430 core\nlayout(local_size_x = 1) in;\n" + decls
            + "layout(std430, binding = 9) buffer Out { float result; };\nvoid main() { result = " + sum + "; }\n";
        final int cs = GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source);
        assertLinkFails(expected, cs);
    }

    private static void assertLinkFails(String expectedLog, int... shaders) {
        final int program = GLSMPrograms.glCreateProgram();
        try {
            for (final int shader : shaders) {
                GLSMPrograms.glAttachShader(program, shader);
            }
            GLSMPrograms.glLinkProgram(program);
            assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS), "link should fail");
            final String log = GLSMPrograms.glGetProgramInfoLog(program, 4096);
            assertTrue(log.contains(expectedLog), () -> "info log should name the count: " + log);
        } finally {
            for (final int shader : shaders) {
                GLSMPrograms.glDeleteShader(shader);
            }
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static void storageBuffers(StringBuilder decls, StringBuilder sum, String qualifier) {
        for (int i = 0; i <= 8; i++) {
            decls.append("layout(std430, binding = ").append(i).append(") " + qualifier + " buffer B").append(i).append(" { float v").append(i).append("; };\n");
            sum.append(" + v").append(i);
        }
    }
}
