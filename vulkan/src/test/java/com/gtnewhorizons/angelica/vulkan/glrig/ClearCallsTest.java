package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK13;

import java.util.concurrent.atomic.AtomicBoolean;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class ClearCallsTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;

    private int fbo(int... colors) {
        final int fbo = tex.fbo(FBO);
        Tex.attachAll(colors);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        return fbo;
    }

    private static long passes() {
        return GlRig.submitAndTakeCounters()[RecorderCounters.RENDER_PASSES];
    }

    @Test
    void onlyClearsThatNoDrawFollowsArePassesOfTheirOwn() {
        final int[] colors = new int[4];
        final int[] fbos = new int[4];
        for (int i = 0; i < 4; i++) {
            fbos[i] = fbo(colors[i] = tex.target(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        }
        final int terrain = fbo(colors[2], colors[3]);
        final int two = programs.link(Draw.COVER_VS, "layout(location = 0) out vec4 a;\nlayout(location = 1) out vec4 b;\nvoid main() { a = b = vec4(1.0); }\n");
        final int sample = programs.link(Draw.COVER_VS, "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texelFetch(tex, ivec2(0), 0); }\n");
        for (int frame = 0; frame < 3; frame++) {
            passes();
            for (int fbo : fbos) {
                GLSMFramebuffer.glBindFramebuffer(FBO, fbo);
                Tex.clear(GREEN);
            }
            GLSMFramebuffer.glBindFramebuffer(FBO, terrain);
            draw.cover(two);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, colors[3]);
            GLSMFramebuffer.glBindFramebuffer(FBO, fbos[0]);
            draw.cover(sample);
            assertEquals(3, passes(), "two draws, and one for the target that nothing draws to, frame " + frame);
        }
    }

    @Test
    void framebufferZeroTakesTheFrontAndTheSecondSlotAsItsBack() {
        GLSMFramebuffer.glDrawBuffer(GL11.GL_FRONT);
        Tex.clear(BLUE);
        Tex.assertAll(BLUE, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "front");
        GLSMFramebuffer.glDrawBuffers(new int[] {GL11.GL_NONE, GL11.GL_BACK_LEFT});
        Tex.clear(GREEN);
        Tex.scissor(0, 0, TEXTURE_SIZE, 3);
        Tex.clear(BLUE);
        Tex.noScissor();
        GlRig.nextFrame();
        Approximations.forget(Approximation.FRONT_BUFFER_READ);
        GLSMFramebuffer.glReadBuffer(GL11.GL_FRONT);
        final Tex.Texel rows = (_, y) -> y < 3 ? BLUE : GREEN;
        Tex.assertTexels(TEXTURE_SIZE, rows, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "the front after a present");
        assertTrue(Approximations.reported(Approximation.FRONT_BUFFER_READ));
        final int copy = tex.black(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        tex.draws(copy);
        GLSMFramebuffer.glBlitFramebuffer(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        Tex.assertTexels(TEXTURE_SIZE, rows, Tex.rgbaOf(copy, 0, TEXTURE_SIZE, TEXTURE_SIZE), "blitted after a present");
    }

    @Test
    void theEndOfThePassesWaitsForTheWorkerThatBuildsThem() throws Exception {
        final Object passes = GlRigAccess.newPasses(GlRig.session());
        final FakeDriver fake = new FakeDriver();
        final Thread ending = Thread.currentThread();
        final AtomicBoolean ended = new AtomicBoolean();
        final AtomicBoolean waited = new AtomicBoolean();
        try (Faults failing = Faults.failedBuilds(fake, VK13.VK_ERROR_UNKNOWN)) {
            fake.hold("CreateGraphicsPipelines");
            Reflect.invoke(passes, "prepare", new Class<?>[0]);
            assertTrue(fake.awaitHeld(1), "nothing is built on a worker");
            final TestThreads.Worker releases = TestThreads.start("releases", () -> {
                while (!ended.get() && !waited.get()) {
                    waited.set(ending.getState() == Thread.State.BLOCKED);
                }
                fake.release();
            });
            Reflect.invoke(passes, "destroy", new Class<?>[0]);
            ended.set(true);
            releases.join();
        }
        assertTrue(waited.get());
        assertFalse(Failures.drain().isEmpty(), "the build that was held fails");
    }
}
