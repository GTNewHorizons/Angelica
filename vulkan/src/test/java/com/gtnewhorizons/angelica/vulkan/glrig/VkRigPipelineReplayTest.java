package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
