package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@VkGlRig
@Timeout(120)
class VkRigPipelineReplayTest extends GlSuite {

    private static final String PACK = "pack";

    @TempDir Path disk;

    private final PipelineCache pipelines = Reflect.get(GlRig.session(), "pipelines");

    @BeforeEach
    void setUp() {
        ShaderDiskCache.configure(disk, "replay");
        draw.target();
        startAnew();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        startAnew();
        awaitReplay();
        Reflect.set(pipelines, "packKnown", false);
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
    }

    private void startAnew() {
        RenderSystem.onShaderPackReloaded("");
        pipelines.save();
        final Object log = Reflect.get(pipelines, "pipelineLog");
        synchronized (log) {
            Reflect.<Map<?, ?>>get(log, "books").clear();
        }
        RenderSystem.onShaderPackReloaded("empty");
        RenderSystem.onShaderPackReloaded("");
    }

    private void awaitReplay() throws InterruptedException {
        final Set<?> replays = Reflect.get(pipelines, "replays");
        for (final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60L); !replays.isEmpty(); Thread.sleep(1L)) {
            assertTrue(System.nanoTime() < end, "the replay does not end");
        }
    }

    private int inDraws() {
        final Object times = Reflect.get(pipelines, "inDraws");
        return Reflect.<Integer>get(times, "built") + Reflect.<Integer>get(times, "waited");
    }

    private int loadAndDraw(boolean endLoad) throws InterruptedException {
        RenderSystem.onShaderPackReloaded(PACK);
        final int[] linked = new int[2];
        for (int i = 0; i < 2; i++) {
            linked[i] = new Programs().link(Draw.POSITION_VS, "uniform vec4 u_color;\nout vec4 color;\nvoid main() { color = u_color." + (i == 0 ? "rgba" : "bgra") + "; }\n");
        }
        if (endLoad) RenderSystem.onShaderPackReloaded(PACK);
        awaitReplay();
        final int before = inDraws();
        draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        for (int program : linked) {
            GLSMPrograms.glUseProgram(program);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            GLSMDraws.glDrawArrays(GL11.GL_LINES, 0, 4);
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
            GLSMBlend.glColorMask(true, false, true, true);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMEnable.glDisable(GL11.GL_BLEND);
        }
        final int built = inDraws() - before;
        GLSMPrograms.glUseProgram(0);
        for (int program : linked) {
            GLSMPrograms.glDeleteProgram(program);
        }
        return built;
    }

    @ParameterizedTest(name = "the load has ended: {0}")
    @ValueSource(booleans = {true, false})
    void aSecondSessionBuildsNoPipelineInADraw(boolean endLoad) throws InterruptedException {
        assertTrue(loadAndDraw(true) >= 4, "the first session builds in its draws");
        startAnew();
        assertEquals(0, loadAndDraw(endLoad));
    }

    private void awaitWorkers() throws InterruptedException {
        final Map<?, ?> started = Reflect.get(pipelines, "started");
        for (final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60L); !started.isEmpty(); Thread.sleep(1L)) {
            assertTrue(System.nanoTime() < end, "the workers do not end");
        }
    }

    private static final String STORES = "layout(std430, binding = 0) buffer Out { uint written; };\nout vec4 color;\nvoid main() { written = 1u; color = vec4(1.0); }\n";

    @ParameterizedTest
    @CsvSource({"one that is redrawn each frame, true", "another framebuffer, false", "no world, false", "a program that stores, false"})
    void onlyAFramebufferRedrawnEachFrameLeavesUnbuiltDrawsOut(String what, boolean leftOut) throws InterruptedException {
        assumeFalse(GlRig.device().caps().has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY));
        final Draw.Target target = draw.target();
        if (!what.startsWith("another")) GLSMFramebuffer.markRedrawnEachFrame(target.fbo());
        Tex.clear(0f, 0f, 0f, 0f);
        buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        final boolean before = GLSMDraws.leaveOutUnbuiltDraws(!what.startsWith("no "));
        final int counted = inDraws();
        try {
            draw.cover(programs.link(Draw.COVER_VS, what.endsWith("stores") ? STORES : Draw.WHITE_FS));
            assertEquals(leftOut ? 0 : -1, target.read()[0]);
            awaitWorkers();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            GLSMDraws.leaveOutUnbuiltDraws(before);
        }
        assertEquals(-1, target.read()[0]);
        assertEquals(leftOut ? 0 : 1, inDraws() - counted);
    }

    @ParameterizedTest(name = "mode {0}")
    @ValueSource(ints = {GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN, GL11.GL_QUADS})
    void aPreparedDrawOfAFlatProgramBuildsNothing(int mode) throws InterruptedException {
        final Draw.Target target = draw.target();
        Tex.clear(0f, 0f, 0f, 0f);
        draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        GLSMPrograms.glUseProgram(programs.link("layout(location = 0) in vec2 a_pos;\nflat out vec4 v_color;\nvoid main() { v_color = vec4(1.0); gl_Position = vec4(a_pos, 0.0, 1.0); }\n", "flat in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n"));
        GLSMDraws.prepareDraw(mode);
        awaitWorkers();
        final int before = inDraws();
        GLSMDraws.glDrawArrays(mode, 0, 4);
        assertEquals(before, inDraws());
        assertEquals(-1, target.read()[0]);
    }

    @Test
    void aPreparedDrawBuildsNothing() throws InterruptedException {
        assertTrue(GLSMDraws.preparesDraws());
        final int program = programs.link(Draw.POSITION_VS, "uniform sampler2D a;\nuniform samplerCube b;\nout vec4 color;\nvoid main() { color = vec4(1.0, texture(a, vec2(0.5)).r, texture(b, vec3(1.0)).r, 1.0); }\n");
        final int plain = programs.link(Draw.POSITION_VS, Draw.WHITE_FS);
        final Draw.Target target = draw.target();
        draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        GLSMPrograms.glUseProgram(plain);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        GLSMPrograms.glUseProgram(program);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        Tex.clear(0f, 0f, 0f, 0f);
        GLSMDraws.prepareDraw(GL11.GL_TRIANGLE_STRIP);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, tex.fbo(GL30.GL_FRAMEBUFFER));
        GLSMDraws.prepareDraw(GL11.GL_TRIANGLE_STRIP);
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        awaitWorkers();
        assertEquals(0, target.read()[0], "nothing is drawn");

        final int before = inDraws();
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "b"), 1);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        assertEquals(before, inDraws());
        assertEquals(0xFF0000FF, target.read()[0]);
        GLSMDraws.prepareDraw(GL11.GL_TRIANGLE_STRIP);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMPrograms.glUseProgram(plain);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        assertEquals(-1, target.read()[0], "the draw after a prepared one");
    }
}
