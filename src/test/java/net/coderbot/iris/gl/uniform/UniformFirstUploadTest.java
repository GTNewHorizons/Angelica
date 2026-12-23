package net.coderbot.iris.gl.uniform;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class UniformFirstUploadTest {

    @Test
    void firstZeroVectorReplacesTheShaderDefault() {
        final int program = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, "#version 330 core\nuniform vec3 u = vec3(1);\nout vec4 color;\nvoid main() { color = vec4(u, 0.0); }\n");
        try {
            GLSMPrograms.glUseProgram(program);
            final int location = GLSMPrograms.glGetUniformLocation(program, "u");
            assertEquals(1f, first(program, location), "setup: the shader default");
            new Vector3Uniform(location, Vector3f::new).update();
            assertEquals(0f, first(program, location));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static float first(int program, int location) {
        final FloatBuffer value = BufferUtils.createFloatBuffer(16);
        GLSMPrograms.glGetUniform(program, location, value);
        return value.get(0);
    }
}
