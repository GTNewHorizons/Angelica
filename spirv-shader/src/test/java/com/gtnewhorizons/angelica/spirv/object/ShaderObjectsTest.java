package com.gtnewhorizons.angelica.spirv.object;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.StageStore;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransformChain;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;

import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ShaderObjectsTest {

    private static final int DEFAULT_UBO_BINDING = 0;

    private static final String VERTEX = """
        #version 330 core
        #define ORIGIN vec4(0.0)
        void main() { gl_Position = ORIGIN; } // trailing comment
        """;

    private static final String OTHER_VERTEX = """
        #version 330 core
        void main() { gl_Position = vec4(1.0); }
        """;

    private static final String BROKEN = """
        #version 330 core
        void main() { undeclared = 1.0; }
        """;

    private boolean policyThrows;
    private String policySource;

    private final BindingPolicy<String> policy = new BindingPolicy<>() {
        @Override
        public BindingAssignment<String> assign(long compiler, long resources, MemoryStack stack, int glShaderType) {
            if (policyThrows) throw new IllegalStateException("policy");
            return new BindingAssignment<>(new Int2IntOpenHashMap(), new Int2IntOpenHashMap(), "assigned");
        }

        @Override
        public BindingPolicy<String> forStage(ByteBuffer spirv, String source) {
            policySource = source;
            return this;
        }

        @Override
        public String emptyMap() {
            return "empty";
        }
    };

    private static final StageStore<String> NO_DISK = new StageStore<>("none", 0, ShaderTransformChain.SDL_OPTIONS) {
        @Override public boolean positionChain(int glShaderType) { return false; }
        @Override protected void writeBindings(DataOutputStream out, String bindings) { throw new UnsupportedOperationException(); }
        @Override protected String readBindings(ByteBuffer in) { throw new UnsupportedOperationException(); }
    };

    private final PrewarmCache<String> prewarmed = new PrewarmCache<>(policy, ShaderTransformChain.SDL_OPTIONS, DEFAULT_UBO_BINDING, NO_DISK);
    private final StageCompiler<String> compiler = new StageCompiler<>(prewarmed, NO_DISK);
    private final ShaderObjects<String, LinkedProgram> objects = new ShaderObjects<>(compiler, () -> new LinkedProgram(16));

    @AfterEach
    void releaseAll() {
        objects.releaseAll(program -> {});
    }

    private int attachedVertexShader(int program) {
        final int shader = objects.createShader(GL20.GL_VERTEX_SHADER);
        objects.attach(program, shader);
        return shader;
    }

    private ShaderObject<String> newShader(int type) {
        return objects.shader(objects.createShader(type));
    }

    private void compile(ShaderObject<String> shader, String source) {
        compiler.source(shader, source);
        compiler.compile(shader);
    }

    @Test
    void detachThenDeleteFreesTheShaderWhileItsProgramLives() {
        final int program = objects.createProgram();
        final int id = attachedVertexShader(program);
        final ShaderObject<String> shader = objects.shader(id);
        compile(shader, VERTEX);
        assertNotNull(shader.spirv, "setup: compiled");

        objects.detach(program, id);
        objects.deleteShader(id);

        assertNull(objects.shader(id));
        assertNull(shader.spirv, "the SPIR-V is freed with the shader");
        assertNotNull(objects.program(program));
    }

    @Test
    void deletedShaderLivesUntilTheLastProgramLetsGo() {
        final int first = objects.createProgram();
        final int second = objects.createProgram();
        final int shader = attachedVertexShader(first);
        objects.attach(second, shader);

        objects.deleteShader(shader);
        objects.detach(first, shader);
        assertNotNull(objects.shader(shader), "still attached to the second program");
        objects.deleteProgram(second, false);
        assertNull(objects.shader(shader));
    }

    @Test
    void deletedCurrentProgramIsHandedOverOnceItStopsBeingCurrent() {
        final int id = objects.createProgram();
        final LinkedProgram program = objects.program(id);

        assertNull(objects.deleteProgram(id, true), "still in use");
        assertSame(program, objects.program(id));
        assertSame(program, objects.programNoLongerCurrent(id));
        assertNull(objects.program(id));
    }

    @Test
    void unusedProgramIsHandedOverAtOnce() {
        final int id = objects.createProgram();
        final LinkedProgram program = objects.program(id);

        assertSame(program, objects.deleteProgram(id, false));
        assertNull(objects.program(id));
    }

    @Test
    void liveProgramSurvivesNoLongerBeingCurrent() {
        final int id = objects.createProgram();

        assertNull(objects.programNoLongerCurrent(id));
        assertNotNull(objects.program(id));
    }

    @Test
    void policySeesTheSourceBeingCompiled() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compile(shader, VERTEX);
        assertEquals(shader.source, policySource);
    }

    @Test
    void attachingTwiceCountsOnce() {
        final int program = objects.createProgram();
        final int shader = attachedVertexShader(program);
        objects.attach(program, shader);

        objects.detach(program, shader);
        objects.deleteShader(shader);

        assertNull(objects.shader(shader));
    }

    @Test
    void detachingAnUnattachedShaderChangesNothing() {
        final int program = objects.createProgram();
        final int shader = attachedVertexShader(program);
        objects.detach(objects.createProgram(), shader);

        objects.deleteShader(shader);

        assertNotNull(objects.shader(shader), "the first program still holds it");
    }

    @Test
    void attachedShadersAreListedInAttachOrder() {
        final int program = objects.createProgram();
        final int fragment = objects.createShader(GL20.GL_FRAGMENT_SHADER);
        objects.attach(program, fragment);
        final int detached = attachedVertexShader(program);
        final int vertex = attachedVertexShader(program);
        objects.detach(program, detached);

        final IntBuffer names = IntBuffer.allocate(4);

        assertEquals(2, objects.attachedCount(program));
        assertEquals(2, objects.copyAttached(program, names));
        assertArrayEquals(new int[] { fragment, vertex, 0, 0 }, names.array());
    }

    @Test
    void attachedShadersStopAtTheBufferLimit() {
        final int program = objects.createProgram();
        final int first = attachedVertexShader(program);
        objects.attach(program, objects.createShader(GL20.GL_FRAGMENT_SHADER));

        final IntBuffer names = IntBuffer.allocate(1);

        assertEquals(1, objects.copyAttached(program, names));
        assertEquals(first, names.get(0));
    }

    @Test
    void shadersAndProgramsShareOneNameSpace() {
        final int shader = objects.createShader(GL20.GL_VERTEX_SHADER);
        final int program = objects.createProgram();

        assertNotEquals(shader, program);
        assertNull(objects.program(shader));
        assertNull(objects.shader(program));
    }

    @Test
    void programsSurviveTableGrowth() {
        final int first = objects.createProgram();
        final LinkedProgram expected = objects.program(first);
        int last = first;
        for (int i = 0; i < 1000; i++) last = objects.createProgram();

        assertSame(expected, objects.program(first));
        assertNotNull(objects.program(last));
        assertNull(objects.program(last + 1));
    }

    @Test
    void sourceKeepsTheOriginalNextToTheTransformedText() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compiler.source(shader, VERTEX + '\0');

        assertEquals(VERTEX, shader.rawSource);
        assertEquals(ShaderTransform.applyPrewarmTransformsFull(ShaderTransformChain.SDL_OPTIONS, VERTEX, GL20.GL_VERTEX_SHADER, null, null).source(), shader.source);
    }

    @Test
    void twoShadersOnOneStageFailTheLinkAndNameTheStage() {
        final int id = objects.createProgram();
        final LinkedProgram program = objects.program(id);
        program.linked = true;
        attachedVertexShader(id);
        objects.attach(id, objects.createShader(GL20.GL_FRAGMENT_SHADER));
        objects.attach(id, objects.createShader(GL20.GL_FRAGMENT_SHADER));

        assertNull(objects.stagesOrFailLink(program));
        assertFalse(program.linked);
        assertEquals("More than one fragment shader is attached", program.infoLog);
    }

    @Test
    void stagesAreIndexedByShaderType() {
        final int program = objects.createProgram();
        final int vertex = attachedVertexShader(program);
        final int control = objects.createShader(GL40.GL_TESS_CONTROL_SHADER);
        objects.attach(program, control);

        final ShaderObject<String>[] stages = objects.stagesOrFailLink(objects.program(program));

        assertSame(objects.shader(vertex), stages[ShaderType.VERTEX.ordinal()]);
        assertSame(objects.shader(control), stages[ShaderType.TESSELATION_CONTROL.ordinal()]);
        assertNull(stages[ShaderType.FRAGMENT.ordinal()]);
    }

    @Test
    void stagesAreCopiedInStageOrderInsideTheMonitor() {
        final int program = objects.createProgram();
        final int fragment = objects.createShader(GL20.GL_FRAGMENT_SHADER);
        objects.attach(program, fragment);
        final int vertex = attachedVertexShader(program);
        objects.deleteShader(vertex);
        final Integer[] expected = new Integer[ShaderType.values().length];
        expected[ShaderType.VERTEX.ordinal()] = vertex;
        expected[ShaderType.FRAGMENT.ordinal()] = fragment;

        final Integer[] ids = objects.copyStagesOrFailLink(objects.program(program), Integer[]::new, shader -> {
            assertTrue(Thread.holdsLock(objects), "another thread could free the shader");
            return shader.id;
        });

        assertArrayEquals(expected, ids);
    }

    @Test
    void nothingIsCopiedWhenTwoShadersShareAStage() {
        final int program = objects.createProgram();
        attachedVertexShader(program);
        attachedVertexShader(program);

        assertNull(objects.copyStagesOrFailLink(objects.program(program), Integer[]::new, shader -> fail("copied shader " + shader.id)));
        assertEquals("More than one vertex shader is attached", objects.program(program).infoLog);
    }

    @Test
    void theProgramVersionIsTheHighestOneCompiled() {
        final int program = objects.createProgram();
        final ShaderObject<String> vertex = objects.shader(attachedVertexShader(program));
        final ShaderObject<String> fragment = newShader(GL20.GL_FRAGMENT_SHADER);
        objects.attach(program, fragment.id);
        compile(vertex, VERTEX.replace("330", "420"));
        compile(fragment, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n");
        compiler.source(vertex, VERTEX.replace("330", "460"));

        objects.stagesOrFailLink(objects.program(program));
        assertEquals(420, objects.program(program).glslVersion);

        objects.detach(program, vertex.id);
        objects.stagesOrFailLink(objects.program(program));
        assertEquals(330, objects.program(program).glslVersion);
    }

    private static void withWorkersBlocked(Runnable body) throws InterruptedException {
        final CountDownLatch release = new CountDownLatch(1);
        final int workers = AngelicaWorkers.threads();
        final CountDownLatch busy = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            AngelicaWorkers.run(() -> {
                busy.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        try {
            busy.await();
            body.run();
        } finally {
            release.countDown();
        }
    }

    @Test
    void deletingDuringAQueuedCompileCancelsIt() throws InterruptedException {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        withWorkersBlocked(() -> {
            compiler.source(shader, VERTEX);
            final PendingCompile<String> pending = shader.pending;

            objects.deleteShader(shader.id);
            pending.run();

            assertFalse(pending.result.isDone(), "a cancelled compile must not run");
        });
    }

    @Test
    void newSourceCancelsTheQueuedCompile() throws InterruptedException {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        withWorkersBlocked(() -> {
            compiler.source(shader, BROKEN);
            final PendingCompile<String> first = shader.pending;

            compile(shader, VERTEX);
            first.run();

            assertFalse(first.result.isDone(), "the replaced compile must not run");
        });
        assertTrue(shader.compiled, shader.infoLog);
    }

    @Test
    void failedCompileReportsItsLogAndRecovers() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compile(shader, BROKEN);
        assertFalse(shader.compiled);
        assertTrue(shader.infoLog.contains("undeclared"), shader.infoLog);

        compile(shader, VERTEX);
        assertTrue(shader.compiled);
        assertEquals("", shader.infoLog);
    }

    @Test
    void throwingCompileLeavesTheShaderUncompiled() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compile(shader, VERTEX);
        policyThrows = true;

        assertThrows(CompletionException.class, () -> compile(shader, OTHER_VERTEX));
        assertFalse(shader.compiled);
    }

    @Test
    void sourceWithoutCompileDoesNotReplaceTheCompiledSource() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compile(shader, VERTEX);
        final String compiled = shader.source;
        compiler.source(shader, OTHER_VERTEX);

        assertNotEquals(compiled, shader.source, "setup: the sources differ");
        assertEquals(compiled, shader.compiledSource);
    }

    @Test
    void compilingAgainWithoutNewSourceStaysCompiled() {
        final ShaderObject<String> shader = newShader(GL20.GL_VERTEX_SHADER);
        compile(shader, VERTEX);
        compiler.compile(shader);

        assertTrue(shader.compiled);
        assertEquals("assigned", shader.bindingMap);
    }

    @Test
    void releaseAllHandsOverEveryProgramAndForgetsTheShaders() {
        final int program = objects.createProgram();
        final ShaderObject<String> shader = objects.shader(attachedVertexShader(program));
        compile(shader, VERTEX);
        final LinkedProgram expected = objects.program(program);
        final List<LinkedProgram> released = new ArrayList<>();

        objects.releaseAll(released::add);

        assertEquals(List.of(expected), released);
        assertNull(objects.program(program));
        assertNull(objects.shader(shader.id));
        assertNull(shader.spirv, "the SPIR-V is freed with the shader");
    }
}
