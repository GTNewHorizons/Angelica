package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.junit.jupiter.api.Test;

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
}
