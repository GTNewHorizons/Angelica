package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class ProgramRequestGLTest {

    private static final String VERTEX = "#version 330 core\nout vec2 uv;\nvoid main() { uv = vec2(0.5); gl_Position = vec4(0.0); }";
    private static final String FRAGMENT = "#version 330 core\nin vec2 uv;\nout vec4 color;\nvoid main() { color = vec4(uv, 0.0, 1.0); }";
    private static final String OTHER_INPUT = "#version 330 core\nin vec4 uv;\nout vec4 color;\nvoid main() { color = uv; }";
    private static final String BROKEN = "#version 330 core\nout vec4 color;\nvoid main() { color = vec2(1.0); }";

    @AfterEach
    void deletePrograms() {
        ProgramRequests.discardLeftovers();
        RetainedPrograms.useConfiguration(null);
    }

    @Test
    void beginTakesTheRequestedProgram() {
        assertTrue(request(FRAGMENT));
        final int requested = pendingProgram();
        final Program program = begin(FRAGMENT).build();
        try {
            assertEquals(requested, program.getProgramId());
            assertTrue(pending().isEmpty());
            GLSMPrograms.glUseProgram(requested);
            assertEquals(requested, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        } finally {
            GLSMPrograms.glUseProgram(0);
            program.destroy();
        }
    }

    @Test
    void beginReportsTheLinkErrorOfARequestedProgram() {
        final ShaderCompileException unrequested = assertThrows(ShaderCompileException.class, () -> begin(OTHER_INPUT));
        assertTrue(request(OTHER_INPUT));
        final int requested = pendingProgram();
        final ShaderCompileException e = assertThrows(ShaderCompileException.class, () -> begin(OTHER_INPUT));
        assertEquals("pass", e.getFile());
        assertFalse(e.getLog().isBlank());
        assertEquals(unrequested.getMessage(), e.getMessage());
        assertFalse(GLSMPrograms.glIsProgram(requested));
        assertTrue(pending().isEmpty());
    }

    @Test
    void beginReportsTheCompileErrorOfARequestedProgram() {
        final ShaderCompileException unrequested = assertThrows(ShaderCompileException.class, () -> begin(BROKEN));
        assertFalse(request(BROKEN));
        assertTrue(pending().isEmpty());
        final ShaderCompileException e = assertThrows(ShaderCompileException.class, () -> begin(BROKEN));
        assertEquals("pass.fsh", e.getFile());
        assertFalse(e.getLog().isBlank());
        assertEquals(unrequested.getMessage(), e.getMessage());
    }

    @Test
    void discardDeletesProgramsNobodyTook() {
        assertTrue(request(FRAGMENT));
        final int requested = pendingProgram();
        assertTrue(GLSMPrograms.glIsProgram(requested));
        ProgramRequests.discardLeftovers();
        assertFalse(GLSMPrograms.glIsProgram(requested));
        assertTrue(pending().isEmpty());
    }

    @Test
    void aFullCompileSavesAKeptProgram(@TempDir Path cache) {
        assumeTrue(RenderSystem.supportsProgramBinary());
        final Program built = begin(FRAGMENT).build();
        final int kept = built.getProgramId();
        built.destroy();
        ShaderDiskCache.configure(cache, "t");
        ProgramBinaryCache.setEnabled(true);
        ProgramBinaryCache.usePack("pack");
        ProgramBinaryCache.beginFullCompile();
        try {
            final Program again = begin(FRAGMENT).build();
            assertEquals(kept, again.getProgramId());
            again.destroy();
            final List<CompletableFuture<Boolean>> writes = Reflect.getStatic(ProgramBinaryCache.class, "fullCompileWrites");
            assertEquals(1, writes.size());
            assertTrue(writes.getFirst().join());
        } finally {
            ProgramBinaryCache.finishFullCompile(null);
            ProgramBinaryCache.usePack(null);
            ProgramBinaryCache.setEnabled(false);
            Reflect.setStatic(ShaderDiskCache.class, "root", null);
        }
    }

    private static boolean request(String fragment) {
        return ProgramRequests.request("pass", VERTEX, null, null, null, fragment);
    }

    private static ProgramBuilder begin(String fragment) {
        return ProgramBuilder.begin("pass", VERTEX, null, fragment, ImmutableSet.of());
    }

    private static Map<?, ArrayDeque<?>> pending() {
        return Reflect.getStatic(ProgramRequests.class, "pending");
    }

    private static int pendingProgram() {
        assertEquals(1, pending().size());
        final int program = Reflect.get(pending().values().iterator().next().getFirst(), "program");
        return program;
    }
}
