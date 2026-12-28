package net.coderbot.iris.gui;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShaderLoadFailureTest {

    private static void assertFailure(String file, String reason, Throwable error) {
        final ShaderLoadFailure failure = ShaderLoadFailure.of("pack", error);
        assertEquals(file, failure.file());
        assertEquals(reason, failure.reason().getUnformattedText());
    }

    @Test
    void compileErrorsNameTheFileAndKeepTheDriverLog() {
        assertFailure("final.fsh", "0:3: type mismatch", new RuntimeException("Failed to compile", new ShaderCompileException("final.fsh", "0:3: type mismatch")));
    }

    @Test
    void terrainCompileErrorsNameTheFileInsteadOfTheProgram() {
        assertFailure("gbuffers_terrain.fsh", "0:7: undeclared", new ShaderCompileException("gbuffers_terrain", new GlShader.CompileException("gbuffers_terrain.fsh", "0:7: undeclared")));
    }

    @Test
    void terrainLinkErrorsNameThePackProgramAndKeepTheLinkLog() {
        assertFailure("gbuffers_terrain", "error: varying v_Foo not written", new ShaderCompileException("gbuffers_terrain", new GlProgram.LinkException("iris:celeritas-chunk-terrain", "error: varying v_Foo not written")));
    }

    @Test
    void unwrappedLinkErrorsNameTheProgram() {
        assertFailure("sodium:chunk_shader", "error: varying v_Foo not written", new GlProgram.LinkException("sodium:chunk_shader", "error: varying v_Foo not written"));
    }

    @Test
    void transformErrorsNameTheProgramAndGiveTheRootCause() {
        assertFailure("composite1", "line 4:2", new ShaderCompileException("composite1", new RuntimeException("wrapper", new IllegalArgumentException("line 4:2"))));
    }

    @Test
    void otherErrorsGiveTheRootCauseWithoutAFile() {
        assertFailure(null, "no such file", new RuntimeException("wrapper", new IOException("no such file")));
    }

    @Test
    void errorsWithoutAMessageGiveTheirType() {
        assertFailure(null, "java.lang.NullPointerException", new RuntimeException("wrapper", new NullPointerException()));
        assertFailure("final.fsh", "net.coderbot.iris.gl.shader.ShaderCompileException", new ShaderCompileException("final.fsh", ""));
    }

    @Test
    void missingDistantHorizonsSupportIsReportedOncePerPackLoad() {
        final List<?> notices = Reflect.getStatic(ShaderLoadFailure.class, "notices");
        ShaderLoadFailure.clear();
        ShaderLoadFailure.reportNoDistantHorizons("pack");
        ShaderLoadFailure.reportNoDistantHorizons("pack");
        assertEquals(1, notices.size());
        ShaderLoadFailure.clear();
        ShaderLoadFailure.reportNoDistantHorizons("pack");
        assertEquals(1, notices.size());
        ShaderLoadFailure.clear();
    }
}
