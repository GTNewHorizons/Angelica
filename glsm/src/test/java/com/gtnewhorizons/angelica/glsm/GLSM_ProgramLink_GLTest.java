package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class GLSM_ProgramLink_GLTest {

    @Test
    void ownVertexShaderReplacesTheGeneratedOneOnRelink() {
        final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, GlTestSupport.TRIVIAL_FS);
        final int vertex = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, GlTestSupport.TRIVIAL_VS);
        final int program = GlTestSupport.linkKeeping(fragment);
        try {
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GLSMPrograms.glGetProgramInfoLog(program, 4096));
            assertEquals(2, GLSMPrograms.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS), "only the application's shaders are attached");
        } finally {
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    @ParameterizedTest(name = "after {0} characters")
    @ValueSource(ints = {0, 70_000})
    void ownInputsOfAFragmentOnlyProgramReadZero(int padding) {
        final String fragment = "#version 330 core\n//" + "x".repeat(padding) + """

            struct Pair { vec2 a; float b[2]; };
            in vec4 own;
            in Pair pair;
            in Block { vec3 tint; flat int id; } block;
            out vec4 color;
            void main() { color = own + vec4(pair.a, pair.b[1], 0.0) + vec4(block.tint, float(block.id)) + vec4(0.2, 0.4, 0.6, 1.0); }
            """;
        assertDraws(GlTestSupport.link(GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, fragment)), "336699ff");
    }

    @Test
    void theMaterialIsUploadedWhenOnlyDiffuseIsUsed() {
        final int program = GlTestSupport.link(GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nstruct Material { vec4 diffuse; };\nuniform Material angelica_FrontMaterial;\nout vec4 color;\nvoid main() { color = angelica_FrontMaterial.diffuse; }\n"));
        GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_DIFFUSE, GlTestSupport.floats(0.2f, 0.4f, 0.6f, 1.0f));
        try {
            assertDraws(program, "336699ff");
        } finally {
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_DIFFUSE, GlTestSupport.floats(0.8f, 0.8f, 0.8f, 1.0f));
        }
    }

    @ParameterizedTest(name = "own vertex shader: {0}")
    @ValueSource(booleans = {true, false})
    void legacyTextureCoordinatesGoThroughTheTextureMatrix(boolean ownVertexShader) {
        final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 120\nvoid main() { gl_FragColor = vec4(gl_TexCoord[0].xy, 0.0, 1.0); }\n");
        final int program = ownVertexShader
            ? GlTestSupport.link(GlTestSupport.compile(GL20.GL_VERTEX_SHADER, "#version 120\nvoid main() { gl_TexCoord[0] = gl_TextureMatrix[0] * gl_MultiTexCoord0; gl_Position = ftransform(); }\n"), fragment)
            : GlTestSupport.link(fragment);
        GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glScalef(2.0f, 4.0f, 1.0f);
        try {
            assertDraws(program, "336600ff");
        } finally {
            GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        }
    }

    @ParameterizedTest(name = "linked and failed: {0}")
    @ValueSource(booleans = {false, true})
    void usingAProgramThatNeverLinkedKeepsTheCurrentOne(boolean failedLink) {
        final int good = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
        final int bad = GLSMPrograms.glCreateProgram();
        try {
            if (failedLink) {
                attachTwoMains(bad);
                GLSMPrograms.glLinkProgram(bad);
                assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(bad, GL20.GL_LINK_STATUS), "two mains must not link");
            }
            for (int current : new int[] {good, 0}) {
                GLSMPrograms.glUseProgram(current);
                GlTestSupport.drainGlsmErrors();
                GLSMPrograms.glUseProgram(bad);
                assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "binding a program that never linked");
                assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "the rejected program must not reach the driver");
                assertEquals(current, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "the current program must stay");
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(bad);
            GLSMPrograms.glDeleteProgram(good);
        }
    }

    @Test
    void aFailedRelinkLeavesTheCurrentProgramCurrent() {
        final int program = currentProgramWithAFailedRelink();
        try {
            GLSMPrograms.glUseProgram(program);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "rebinding the current program after its failed relink");
            assertEquals(program, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "the program must stay current");
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void aFailedRelinkCannotBeMadeCurrentAgain() {
        final int program = currentProgramWithAFailedRelink();
        final int other = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, GlTestSupport.TRIVIAL_FS);
        try {
            GLSMPrograms.glUseProgram(other);
            GlTestSupport.drainGlsmErrors();
            GLSMPrograms.glUseProgram(program);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "binding a program whose last link failed");
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "the rejected program must not reach the driver");
            assertEquals(other, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "the other program must stay current");
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteProgram(other);
        }
    }

    @Test
    void aRejectedProgramLeavesFixedFunctionActive() {
        final int bad = GLSMPrograms.glCreateProgram();
        try {
            GLSMPrograms.glUseProgram(0);
            GlTestSupport.drainGlsmErrors();
            assertTrue(GLStateManager.ctx().ffp.isActive(), "glUseProgram(0) must activate fixed function");
            GLSMPrograms.glUseProgram(bad);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "binding a program that never linked");
            assertTrue(GLStateManager.ctx().ffp.isActive(), "a rejected program must leave fixed function active");
        } finally {
            GLSMPrograms.glDeleteProgram(bad);
        }
    }

    private static int currentProgramWithAFailedRelink() {
        final int program = GlTestSupport.link(GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(0.2, 0.4, 0.6, 1.0); }\n"));
        GLSMPrograms.glUseProgram(program);
        attachTwoMains(program);
        GLSMPrograms.glLinkProgram(program);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS), "the relink must fail");
        GlTestSupport.drainGlsmErrors();
        return program;
    }

    private static void attachTwoMains(int program) {
        for (int i = 0; i < 2; i++) {
            final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, GlTestSupport.TRIVIAL_FS);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    private static void assertDraws(int program, String expected) {
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int vbo = GLSMBuffers.glGenBuffers();
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, GlTestSupport.floats(-1, -1, 0.1f, 0.1f, 3, -1, 0.1f, 0.1f, -1, 3, 0.1f, 0.1f), GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glVertexAttribPointer(Usage.POSITION.getAttributeLocation(), 2, GL11.GL_FLOAT, false, 16, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(Usage.POSITION.getAttributeLocation());
            GLSMVertexInput.glVertexAttribPointer(Usage.PRIMARY_UV.getAttributeLocation(), 2, GL11.GL_FLOAT, false, 16, 8L);
            GLSMVertexInput.glEnableVertexAttribArray(Usage.PRIMARY_UV.getAttributeLocation());
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            GLSMRasterizer.glViewport(0, 0, 4, 4);
            GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMPrograms.glUseProgram(program);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4).order(ByteOrder.BIG_ENDIAN);
            GLSMFramebuffer.glReadPixels(1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(expected, String.format("%08x", pixel.getInt(0)));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(vbo);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMRasterizer.glViewport(0, 0, 800, 600);
        }
    }
}
