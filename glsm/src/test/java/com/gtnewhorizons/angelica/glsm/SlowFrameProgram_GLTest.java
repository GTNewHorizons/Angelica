package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.SharedDrawable;

import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class SlowFrameProgram_GLTest {

    private SharedDrawable splashDrawable;
    private int program;

    @AfterEach
    void cleanup() {
        Reflect.setStatic(SlowFrameLog.class, "active", null);
        GLSMPrograms.glUseProgram(0);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        if (splashDrawable != null) DrawableContexts.destroy(splashDrawable);
    }

    private static int shader(int type, String source) {
        final int shader = GLSMPrograms.glCreateShader(type);
        GLSMPrograms.glShaderSource(shader, source);
        GLSMPrograms.glCompileShader(shader);
        return shader;
    }

    @Test
    void programIsReadFromTheContextInUseNotTheOneAtInstall() throws Exception {
        splashDrawable = new SharedDrawable(Display.getDrawable());
        GLStateManager.makeCurrent(splashDrawable);
        SlowFrameLog.install(() -> true);
        GLStateManager.releaseContext(splashDrawable);
        GLStateManager.makeCurrent(Display.getDrawable());

        program = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glAttachShader(program, shader(GL20.GL_VERTEX_SHADER, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }\n"));
        GLSMPrograms.glAttachShader(program, shader(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n"));
        GLSMPrograms.glLinkProgram(program);
        SlowFrameLog.nameProgram(program, "gbuffers_entities");
        GLSMPrograms.glUseProgram(program);

        final Object log = Reflect.getStatic(SlowFrameLog.class, "active");
        final Supplier<String> current = Reflect.get(log, "program");
        assertEquals("gbuffers_entities", current.get());
    }
}
