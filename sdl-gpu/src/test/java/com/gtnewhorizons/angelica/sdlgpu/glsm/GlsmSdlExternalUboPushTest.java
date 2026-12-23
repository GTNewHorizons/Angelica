package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.ffp.LogicOpFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.FloatBuffer;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.SIZE;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.describe;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.pixelAt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlExternalUboPushTest {

    private static final String VERT = """
        #version 330 core
        layout(location = 0) in vec3 a_Position;
        void main() {
            gl_Position = vec4(a_Position, 1.0);
        }
        """;

    private static final String FRAG = """
        #version 330 core
        layout(std140) uniform Tint {
            vec4 color;
        };
        out vec4 fragColor;
        void main() {
            fragColor = color;
        }
        """;

    private static final int BINDING = 2;
    private static final int[] UNUSED_COLOR = LogicOpFixture.SOURCES[0];

    private int program;
    private int ubo;

    @AfterEach
    void cleanup() {
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, BINDING, 0);
        if (ubo != 0) GLSMBuffers.glDeleteBuffers(ubo);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        LogicOpFixture.deleteResources();
    }

    @Test
    void subDataBetweenDrawsReachesTheSecondDraw() {
        program = GlTestSupport.program(VERT, FRAG);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), BINDING);

        ubo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, color(1f, 0f, 0f), GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, BINDING, ubo);

        GLSMPrograms.glUseProgram(program);
        LogicOpFixture.quad(UNUSED_COLOR);

        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
        GLSMBuffers.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 0, color(0f, 1f, 0f));
        LogicOpFixture.quad(UNUSED_COLOR);

        final int got = pixelAt(GlsmSdlHeadlessRig.readTarget(), SIZE, SIZE / 2, SIZE / 2);
        assertEquals(0xFF00FF00, got, () -> "second draw must see the sub-data written after the first: " + describe(got));
    }

    @Test
    void relinkWithALargerBlockPushesItAgain() {
        final int vertex = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, VERT);
        final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, FRAG);
        program = GlTestSupport.linkKeeping(vertex, fragment);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), BINDING);

        ubo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, BufferUtils.createFloatBuffer(8).put(color(1f, 0f, 0f)).put(color(0.2f, 0.4f, 0.6f)).flip(), GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, BINDING, ubo);

        GLSMPrograms.glUseProgram(program);
        LogicOpFixture.quad(UNUSED_COLOR);

        GLSMPrograms.glShaderSource(fragment, FRAG.replace("vec4 color;", "vec4 first; vec4 color;"));
        GLSMPrograms.glCompileShader(fragment);
        GLSMPrograms.glLinkProgram(program);
        GLSMPrograms.glDeleteShader(vertex);
        GLSMPrograms.glDeleteShader(fragment);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), BINDING);
        LogicOpFixture.quad(UNUSED_COLOR);

        final int got = pixelAt(GlsmSdlHeadlessRig.readTarget(), SIZE, SIZE / 2, SIZE / 2);
        assertEquals(0xFF336699, got, () -> "the second draw must read the second member: " + describe(got));
    }

    @Test
    void anAlignedUniformRangeBindsAndDraws() {
        for (int limit : new int[] {GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT,
            GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS}) {
            assertTrue(GLSMQueries.glGetInteger(limit) > 0, () -> "no limit reported for 0x" + Integer.toHexString(limit));
        }
        program = GlTestSupport.program(VERT, FRAG);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Tint"), BINDING);

        final int offset = GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT);
        final FloatBuffer data = BufferUtils.createFloatBuffer(offset / Float.BYTES + 4);
        data.put(color(1f, 0f, 0f));
        data.position(offset / Float.BYTES);
        data.put(color(0f, 1f, 0f)).flip();

        ubo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, data, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, BINDING, ubo, offset, 4L * Float.BYTES);
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        assertEquals(ubo, GLSMQueries.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, BINDING));

        GLSMPrograms.glUseProgram(program);
        LogicOpFixture.quad(UNUSED_COLOR);

        final int got = pixelAt(GlsmSdlHeadlessRig.readTarget(), SIZE, SIZE / 2, SIZE / 2);
        assertEquals(0xFF00FF00, got, () -> "the draw must read the bound range: " + describe(got));
    }

    @Test
    void aStorageBindingPastSixteenIsAccepted() {
        ubo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ubo);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
        GlTestSupport.drainGlsmErrors();
        try {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 17, ubo);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "storage binding 17 must be in range");
            assertEquals(ubo, GLSMQueries.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 17));
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 17, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        }
    }

    private static FloatBuffer color(float r, float g, float b) {
        final FloatBuffer buf = BufferUtils.createFloatBuffer(4);
        buf.put(r).put(g).put(b).put(1f).flip();
        return buf;
    }
}
