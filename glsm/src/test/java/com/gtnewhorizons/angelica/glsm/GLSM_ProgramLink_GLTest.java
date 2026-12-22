package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
