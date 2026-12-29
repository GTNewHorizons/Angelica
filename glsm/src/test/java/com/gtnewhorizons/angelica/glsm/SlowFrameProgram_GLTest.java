package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.SharedDrawable;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class SlowFrameProgram_GLTest {

    private SharedDrawable splashDrawable;
    private int program;
    private int vao;
    private int indexBuffer;

    @AfterEach
    void cleanup() {
        Reflect.setStatic(SlowFrameLog.class, "active", null);
        SlowFrameLog.recordDraws(false);
        GLSMPrograms.glUseProgram(0);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        GLSMVertexInput.glBindVertexArray(0);
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (indexBuffer != 0) GLSMBuffers.glDeleteBuffers(indexBuffer);
        if (splashDrawable != null) DrawableContexts.destroy(splashDrawable);
    }

    private static int shader(int type, String source) {
        final int shader = GLSMPrograms.glCreateShader(type);
        GLSMPrograms.glShaderSource(shader, source);
        GLSMPrograms.glCompileShader(shader);
        return shader;
    }

    private void useProgram() {
        program = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glAttachShader(program, shader(GL20.GL_VERTEX_SHADER, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }\n"));
        GLSMPrograms.glAttachShader(program, shader(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n"));
        GLSMPrograms.glLinkProgram(program);
        SlowFrameLog.nameProgram(program, "gbuffers_entities");
        GLSMPrograms.glUseProgram(program);
    }

    private void assertRecorded(String call, Runnable draw) {
        final FirstDraws draws = Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "firstDraws");
        draws.forget(program);
        for (int i = 0; i < 4; i++) draws.nextFrame();
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glUseProgram(program);
        draw.run();
        final StringBuilder line = new StringBuilder();
        draws.append(line, 3);
        assertTrue(line.toString().contains("0 frames ago gbuffers_entities (first draw; "), call + line);
    }

    @Test
    void everyKindOfDrawIsRecorded() {
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        SlowFrameLog.recordDraws(true);
        useProgram();
        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        indexBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, BufferUtils.createIntBuffer(3), GL15.GL_STATIC_DRAW);
        final int mode = GL11.GL_TRIANGLES;
        final int type = GL11.GL_UNSIGNED_INT;
        assertRecorded("glDrawArrays", () -> GLSMDraws.glDrawArrays(mode, 0, 3));
        assertRecorded("glDrawElements", () -> GLSMDraws.glDrawElements(mode, 3, type, 0L));
        assertRecorded("glDrawArraysInstanced", () -> GLSMDraws.glDrawArraysInstanced(mode, 0, 3, 2));
        assertRecorded("glDrawElementsInstanced", () -> GLSMDraws.glDrawElementsInstanced(mode, 3, type, 0L, 2));
        assertRecorded("glDrawElementsBaseVertex", () -> GLSMDraws.glDrawElementsBaseVertex(mode, 3, type, 0L, 0));
        assertRecorded("glDrawRangeElements", () -> GLSMDraws.glDrawRangeElements(mode, 0, 2, 3, type, 0L));
    }

    @Test
    void nothingIsRecordedWhileOff() {
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        useProgram();
        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        final FirstDraws draws = Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "firstDraws");
        assertEquals(List.of(), draws.replayable(0));
        SlowFrameLog.recordDraws(true);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertEquals(1, draws.replayable(0).size());
    }

    private static String gpuTimes() {
        final StringBuilder line = new StringBuilder();
        Reflect.invoke(Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "gpuTimes"), "append", new Class<?>[] { StringBuilder.class }, line);
        return line.toString();
    }

    private static void markedFrames(int count) {
        for (int i = 0; i < count; i++) {
            SlowFrameLog.onLoopStart(0, false);
            SlowFrameLog.onPresent();
        }
        GLSMDraws.glFinish();
    }

    @Test
    void gpuTimesOfFinishedFramesAreRead() {
        assumeTrue(BackendManager.RENDER_BACKEND.supportsGpuProfiling());
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        markedFrames(2);
        assertEquals("", gpuTimes());
        SlowFrameLog.recordDraws(true);
        markedFrames(20);
        final String times = gpuTimes();
        assertTrue(times.matches(" \\| GPU: 3 frames ago \\d+ ms from start to end, \\d+ ms after the one before; 2 frames ago .*; 0 frames ago \\d+ ms from start to end, \\d+ ms after the one before"), times);
    }

    @Test
    void programIsReadFromTheContextInUseNotTheOneAtInstall() throws Exception {
        splashDrawable = new SharedDrawable(Display.getDrawable());
        GLStateManager.makeCurrent(splashDrawable);
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        GLStateManager.releaseContext(splashDrawable);
        GLStateManager.makeCurrent(Display.getDrawable());

        useProgram();

        final Object log = Reflect.getStatic(SlowFrameLog.class, "active");
        final Supplier<String> current = Reflect.get(log, "program");
        assertEquals("gbuffers_entities", current.get());
    }
}
