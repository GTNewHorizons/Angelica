package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlFrameExtension;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.VertexVariant;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@Timeout(120)
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlAsyncPipelineTest extends GlSuite {

    private static final String STORES = "layout(std430, binding = 0) buffer Out { uint written; };\nout vec4 color;\nvoid main() { written = 1u; color = vec4(1.0); }\n";
    private static final String COUNTS = "#version 430 core\nlayout(binding = 0) uniform atomic_uint count;\nout vec4 color;\nvoid main() { atomicCounterIncrement(count); color = vec4(1.0); }\n";

    private static final String FLAT_VS = "layout(location = 0) in vec2 a_pos;\nflat out vec4 v_color;\nvoid main() { v_color = vec4(1.0); gl_Position = vec4(a_pos, 0.0, 1.0); }\n";
    private static final String FLAT_FS = "flat in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n";
    private static final String LIGHT_VS = "layout(location = 0) in vec2 a_pos;\nlayout(location = 3) in vec4 a_light;\nout vec4 v_color;\nvoid main() { v_color = vec4(a_light.xy / 255.0, 0.0, 1.0); gl_Position = vec4(a_pos, 0.0, 1.0); }\n";
    private static final String LIGHT_FS = "in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n";

    private static final int LONGEST_BUILD_MILLIS = 2000;

    private final PipelineStore store = Reflect.get(BackendManager.RENDER_BACKEND, "pipelineStore");
    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(0f, 0f, 0f, 0f);
    }

    private static ContextState state() {
        return Reflect.<ThreadRegistry<ContextState>>getStatic(SDLGPURenderBackend.class, "registeredStates").current();
    }

    private int heldUp() {
        return Reflect.get(store, "heldUp");
    }

    @ParameterizedTest
    @CsvSource({"one that is redrawn each frame, true", "another framebuffer, false", "no world, false", "a program that stores, false", "a program that counts, false", "a vertex write replay, false", "a logic op, false"})
    void onlyAFramebufferRedrawnEachFrameLeavesUnbuiltDrawsOut(String what, boolean leftOut) throws InterruptedException {
        if (!what.startsWith("another")) GLSMFramebuffer.markRedrawnEachFrame(target.fbo());
        buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        final String fragment;
        if (what.endsWith("stores")) fragment = STORES;
        else fragment = what.endsWith("counts") ? COUNTS : Draw.WHITE_FS;
        final int program = programs.link(Draw.COVER_VS, fragment);
        if (what.endsWith("replay")) BackendManager.RENDER_BACKEND.setVertexWriteReplay(program, new VertexWriteReplaySetup(0, new String[0], new int[0], new IntSupplier[0], 0, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 0, 0, 0));
        if (what.endsWith("op")) GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        final boolean before = GLSMDraws.leaveOutUnbuiltDraws(!what.startsWith("no "));
        final int counted = heldUp();
        try {
            draw.cover(program);
            assertEquals(leftOut ? 0 : -1, target.read()[0]);
            PipelineStoreBackgroundTest.awaitWorkers(store);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            GLSMDraws.leaveOutUnbuiltDraws(before);
            GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
        }
        assertEquals(-1, target.read()[0]);
        assertEquals(leftOut ? 0 : 1, heldUp() - counted);
    }

    @Test
    void theDrawAfterALeftOutOneHasItsOwnPipelineUniformsAndBuffers() throws InterruptedException {
        final int known = programs.color(Tex.RED);
        draw.quad(0, 0, Draw.TARGET_SIZE / 2, Draw.TARGET_SIZE);
        GLSMFramebuffer.markRedrawnEachFrame(target.fbo());
        Tex.clear(0f, 0f, 0f, 0f);
        final int unbuilt = programs.link(Draw.POSITION_VS, "uniform vec4 u_color;\nout vec4 color;\nvoid main() { color = u_color.bgra; }\n");
        final int last = Draw.TARGET_SIZE - 1;
        final boolean before = GLSMDraws.leaveOutUnbuiltDraws(true);
        try {
            GLSMPrograms.glUseProgram(unbuilt);
            Programs.uniform(unbuilt, "u_color", Tex.RED);
            draw.fill();
            GLSMPrograms.glUseProgram(known);
            Programs.uniform(known, "u_color", Tex.GREEN);
            draw.quad(0, 0, Draw.TARGET_SIZE / 2, Draw.TARGET_SIZE);
            final int[] pixels = target.read();
            assertEquals(Tex.GREEN, pixels[0]);
            assertEquals(0, pixels[last]);
            PipelineStoreBackgroundTest.awaitWorkers(store);
            GLSMPrograms.glUseProgram(unbuilt);
            draw.fill();
        } finally {
            GLSMDraws.leaveOutUnbuiltDraws(before);
        }
        assertEquals(Tex.BLUE, target.read()[last]);
    }

    @ParameterizedTest
    @ValueSource(strings = {"strip", "flat strip", "fan", "flat fan", "quads"})
    void aPreparedDrawBuildsNothing(String what) throws InterruptedException {
        final int mode;
        if (what.equals("quads")) mode = GL11.GL_QUADS;
        else mode = what.endsWith("fan") ? GL11.GL_TRIANGLE_FAN : GL11.GL_TRIANGLE_STRIP;
        final Long2LongOpenHashMap built = Reflect.get(store, "map");
        final int builtBefore = built.size();
        draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        GLSMPrograms.glUseProgram(what.startsWith("flat") ? programs.link(FLAT_VS, FLAT_FS) : programs.link(Draw.POSITION_VS, Draw.WHITE_FS));
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER);
        GLSMDraws.prepareDraw(mode);
        PipelineStoreBackgroundTest.awaitWorkers(store);
        assertEquals(builtBefore + 1, built.size());
        assertEquals(0, target.read()[0], "nothing is drawn");

        final int before = heldUp();
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        GLSMDraws.glDrawArrays(mode, 0, 4);
        assertEquals(before, heldUp());
        assertEquals(-1, target.read()[0]);
    }

    @ParameterizedTest(name = "fails: {0}")
    @ValueSource(booleans = {false, true})
    void aDrawThatIsLeftOutLeavesTheConversionOfItsIntegersToTheWorkers(boolean fails) throws InterruptedException {
        GLSMFramebuffer.markRedrawnEachFrame(target.fbo());
        draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        final int light = 64 | 192 << Short.SIZE;
        buf.bound(GL15.GL_ARRAY_BUFFER, light, light, light, light);
        GLSMVertexInput.glVertexAttribPointer(3, 2, GL11.GL_SHORT, false, Integer.BYTES, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(3);
        GLSMPrograms.glUseProgram(programs.link(LIGHT_VS, LIGHT_FS));
        final CountDownLatch release = new CountDownLatch(1);
        final int workers = Reflect.<ThreadPoolExecutor>get(store, "workers").getCorePoolSize();
        for (int i = 0; i < workers; i++) {
            store.start(i + 1, new ProgramObject(), () -> () -> {
                await(release);
                return 0L;
            });
        }
        final boolean before = GLSMDraws.leaveOutUnbuiltDraws(true);
        try {
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            final Collection<VertexVariant> variants = state().boundProgramObj.vertexVariants.values();
            assertEquals(1, variants.size());
            final VertexVariant variant = variants.iterator().next();
            assertNotNull(Reflect.get(variant, "build"), "the drawing thread built it");
            if (fails) Reflect.set(variant, "build", (LongSupplier) () -> 0L);
            release.countDown();
            PipelineStoreBackgroundTest.awaitWorkers(store);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        } finally {
            release.countDown();
            GLSMDraws.leaveOutUnbuiltDraws(before);
        }
        assertEquals(fails ? 0xFF000000 : 0xFF00C040, target.read()[0]);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @ParameterizedTest(name = "deleted: {0}")
    @ValueSource(booleans = {false, true})
    void linkingAgainOrDeletingWaitsForARunningBuild(boolean deleted) throws InterruptedException {
        final int program = programs.link(Draw.COVER_VS, Draw.WHITE_FS);
        draw.cover(program);
        final ProgramObject object = state().boundProgramObj;
        if (deleted) draw.cover(programs.link(Draw.COVER_VS, Draw.WHITE_FS));
        final Thread releasing = Thread.currentThread();
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean ended = new AtomicBoolean();
        store.start(program, object, () -> () -> {
            started.countDown();
            for (int i = 0; i < LONGEST_BUILD_MILLIS && releasing.getState() != Thread.State.TIMED_WAITING; i++) {
                sleep();
            }
            ended.set(true);
            return 0L;
        });
        started.await();
        if (deleted) GLSMPrograms.glDeleteProgram(program);
        else GLSMPrograms.glLinkProgram(program);
        assertTrue(ended.get(), "the shaders were freed during the build");
    }

    private static void sleep() {
        try {
            Thread.sleep(1L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aProgramLinkedAgainNeverGetsAnOldPipelineWhenItsShadersHaveTheOldAddresses() {
        final int program = programs.link(Draw.COVER_VS, Draw.WHITE_FS);
        draw.cover(program);
        final PipelineCache pipeline = state().pipeline;
        final long vertex = pipeline.vertexShader;
        final long fragment = pipeline.fragmentShader;
        final long key = pipeline.computeKey(store, state());
        GLSMPrograms.glLinkProgram(program);
        final long nextVertex = pipeline.vertexShader;
        final long nextFragment = pipeline.fragmentShader;
        pipeline.vertexShader = vertex;
        pipeline.fragmentShader = fragment;
        final long nextKey = pipeline.computeKey(store, state());
        pipeline.vertexShader = nextVertex;
        pipeline.fragmentShader = nextFragment;
        assertNotEquals(key, nextKey);
    }
}
