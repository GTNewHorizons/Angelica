package net.coderbot.iris.gl.shader;

import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import net.coderbot.iris.gl.program.ProgramBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@GLCoreTest
class ShaderCompileErrorGLTest {

    @Test
    void compileErrorCarriesTheFileAndTheDriverLog() {
        final ShaderCompileException e = assertThrows(ShaderCompileException.class, () -> new GlShader(ShaderType.FRAGMENT, "final.fsh", "#version 330 core\nout vec4 color;\nvoid main() { color = vec2(1.0); }"));
        assertEquals("final.fsh", e.getFile());
        assertFalse(e.getLog().isBlank());
    }

    @Test
    void linkErrorCarriesTheProgramAndTheDriverLog() {
        final GlShader vertex = new GlShader(ShaderType.VERTEX, "final.vsh", "#version 330 core\nout vec2 uv;\nvoid main() { uv = vec2(0.5); gl_Position = vec4(0.0); }");
        final GlShader fragment = new GlShader(ShaderType.FRAGMENT, "final.fsh", "#version 330 core\nin vec4 uv;\nout vec4 color;\nvoid main() { color = uv; }");
        try {
            final ShaderCompileException e = assertThrows(ShaderCompileException.class, () -> ProgramCreator.create("final", vertex, fragment));
            assertEquals("final", e.getFile());
            assertFalse(e.getLog().isBlank());
        } finally {
            vertex.destroy();
            fragment.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"out vec4 color;\nvoid main() { color = undeclared; }", "in vec4 uv;\nout vec4 color;\nvoid main() { color = uv; }"})
    void failedCompileOrLinkFreesEveryShaderAndProgram(String fragment) {
        final long before = liveObjects();
        assertThrows(RuntimeException.class, () -> ProgramBuilder.begin("final", "#version 330 core\nout vec2 uv;\nvoid main() { uv = vec2(0.5); gl_Position = vec4(0.0); }", null, "#version 330 core\n" + fragment, ImmutableSet.of()));
        assertEquals(before, liveObjects());
    }

    @Test
    void extraAttributesTakeLocationsInTheOrderGiven() {
        final int program = ProgramCreator.create("final", null, "#version 330 core\nin vec4 second;\nin vec4 first;\nvoid main() { gl_Position = first + second; }", null, null, null, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }", "first", "second");
        assertEquals(0, GLSMPrograms.glGetAttribLocation(program, "first"));
        assertEquals(1, GLSMPrograms.glGetAttribLocation(program, "second"));
        GLSMPrograms.glDeleteProgram(program);
    }

    private static long liveObjects() {
        return IntStream.range(1, 4096).filter(id -> GLSMPrograms.glIsShader(id) || GLSMPrograms.glIsProgram(id)).count();
    }
}
