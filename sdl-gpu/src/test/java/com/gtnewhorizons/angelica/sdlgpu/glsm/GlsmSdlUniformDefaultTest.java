package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlUniformDefaultTest {

    private static final int DEFAULT = 0xFF336699;

    private static final String TINT_VERTEX = """
        #version 330 core
        uniform vec4 tint = vec4(0.2, 0.4, 0.6, 1.0);
        out vec4 fromVertex;
        void main() {
            fromVertex = tint;
            gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
        }
        """;

    private static final String TINT_FRAGMENT = """
        #version 330 core
        uniform vec4 tint = vec4(0.2, 0.4, 0.6, 1.0);
        uniform float scale = 1.0;
        uniform bool on = true;
        uniform vec3 shift;
        out vec4 color;
        void main() { color = on ? vec4(tint.rgb * scale + shift, tint.a) : vec4(1.0); }
        """;

    private static final String ARRAY_FRAGMENT = """
        #version 330 core
        uniform float weight[3] = float[](0.2, 0.4, 0.6);
        out vec4 color;
        void main() { color = vec4(0.0, 0.0, 0.0, 1.0); for (int i = 0; i < 3; i++) color[i] = weight[i]; }
        """;

    private int vao;
    private int program;

    @BeforeEach
    void setUp() {
        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
    }

    @AfterEach
    void tearDown() {
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(program);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMVertexInput.glDeleteVertexArrays(vao);
    }

    private void use(String vertex, String fragment) {
        program = GlTestSupport.program(vertex, fragment);
        GLSMPrograms.glUseProgram(program);
    }

    private int loc(String name) {
        return GLSMPrograms.glGetUniformLocation(program, name);
    }

    private static void beginFrame() {
        GlsmSdlHeadlessRig.beginFrame();
        GlsmSdlHeadlessRig.bindTarget();
    }

    private static void draw() {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private static void assertPixel(int expected, String label) {
        final int got = GlsmSdlHeadlessRig.readTarget(GlsmSdlHeadlessRig.SIZE / 2, GlsmSdlHeadlessRig.SIZE / 2, 1, 1)[0];
        assertEquals(Integer.toHexString(expected), Integer.toHexString(got), label + ": " + GlsmSdlHeadlessRig.describe(got));
    }

    private float[] readUniform(String name, int count) {
        final FloatBuffer buf = MemoryUtil.memCallocFloat(count);
        try {
            GLSMPrograms.glGetUniform(program, loc(name), buf);
            final float[] out = new float[count];
            buf.get(0, out);
            return out;
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    @Test
    void unsetUniformsDrawWithTheirDefaults() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TINT_FRAGMENT);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "no uniform was set");
    }

    @Test
    void unsetArrayDrawsWithItsDefault() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, ARRAY_FRAGMENT);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "weight was not set");

        GLSMPrograms.glUniform1f(loc("weight[1]"), 1f);
        beginFrame();
        draw();
        assertPixel(0xFF33FF99, "only weight[1] was set");
    }

    @Test
    void unsetMatrixDrawsWithItsDefault() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, """
            #version 330 core
            uniform mat2x3 columns = mat2x3(1.0, 1.0, 1.0, 0.2, 0.4, 0.6);
            out vec4 color;
            void main() { color = vec4(columns[1], 1.0); }
            """);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "columns was not set");
    }

    @Test
    void unsetUniformsDispatchWithTheirDefaults() {
        program = GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform ivec2 terms = ivec2(-3, 10);
            uniform uint factor = 6u;
            layout(std430, binding = 2) buffer Out { int result; };
            void main() { result = (terms.x + terms.y) * int(factor); }
            """));
        final int out = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, out);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createIntBuffer(1), GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, out);
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glDispatchCompute(1, 1, 1);

            final IntBuffer read = BufferUtils.createIntBuffer(1);
            GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, read);
            assertEquals(42, read.get(0));
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
            GLSMBuffers.glDeleteBuffers(out);
        }
    }

    @Test
    void differentDefaultsInTwoStagesFailTheLink() {
        final int vertex = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, "#version 330 core\nuniform float signed = 1.0;\nvoid main() { gl_Position = vec4(signed); }\n");
        final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nuniform float signed = 2.0;\nout vec4 color;\nvoid main() { color = vec4(signed); }\n");
        program = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glAttachShader(program, vertex);
        GLSMPrograms.glAttachShader(program, fragment);
        GLSMPrograms.glLinkProgram(program);
        GLSMPrograms.glDeleteShader(vertex);
        GLSMPrograms.glDeleteShader(fragment);
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
        assertEquals("Initializers for uniform 'signed' have differing values", GLSMPrograms.glGetProgramInfoLog(program, 4096));
    }

    @Test
    void getUniformReadsTheDefault() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TINT_FRAGMENT);
        assertArrayEquals(new float[] {0.2f, 0.4f, 0.6f, 1f}, readUniform("tint", 4), 0f, "tint");
        assertArrayEquals(new float[] {1f}, readUniform("on", 1), 0f, "on");
    }

    @Test
    void zeroReplacesTheDefault() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TINT_FRAGMENT);
        GLSMPrograms.glUniform1f(loc("scale"), 0f);
        beginFrame();
        draw();
        assertPixel(0xFF000000, "scale was set to 0");
    }

    @Test
    void relinkRestoresTheDefaults() {
        final int vertex = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, GlsmSdlHeadlessRig.FULLSCREEN_VERTEX);
        final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, TINT_FRAGMENT);
        program = GlTestSupport.linkKeeping(vertex, fragment);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform4f(loc("tint"), 1f, 0f, 0f, 1f);
        GLSMPrograms.glUniform3f(loc("shift"), 0f, 1f, 0f);
        beginFrame();
        draw();
        GLSMPrograms.glLinkProgram(program);
        GLSMPrograms.glDeleteShader(vertex);
        GLSMPrograms.glDeleteShader(fragment);
        assertArrayEquals(new float[] {0.2f, 0.4f, 0.6f, 1f}, readUniform("tint", 4), 0f, "tint after the relink");
        draw();
        assertPixel(DEFAULT, "tint and shift were set before the relink only");
    }

    @Test
    void sameDefaultInTwoStagesLinks() {
        use(TINT_VERTEX, """
            #version 330 core
            uniform vec4 tint = vec4(0.2, 0.4, 0.6, 1);
            in vec4 fromVertex;
            out vec4 color;
            void main() { color = vec4(tint.rg, fromVertex.ba); }
            """);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "both stages declare the same default");
    }

    @Test
    void defaultSurvivesZeroingAnUnwrittenInput() {
        use(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, """
            #version 330 core
            uniform vec4 tint = vec4(0.2, 0.4, 0.6, 1.0);
            in vec4 unwritten;
            out vec4 color;
            void main() { color = tint + unwritten; }
            """);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "the fragment shader was recompiled without its input");
    }

    @Test
    void defaultOfOneStageReachesTheOther() {
        use(TINT_VERTEX, """
            #version 330 core
            uniform vec4 tint;
            in vec4 fromVertex;
            out vec4 color;
            void main() { color = vec4(tint.rg, fromVertex.ba); }
            """);
        beginFrame();
        draw();
        assertPixel(DEFAULT, "tint has a default in the vertex shader only");
    }
}
