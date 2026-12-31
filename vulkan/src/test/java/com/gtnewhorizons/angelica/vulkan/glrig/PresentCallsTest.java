package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.present.PresentAccess;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import com.gtnewhorizons.angelica.vulkan.rig.LiveAllocations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDLVideo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@Tag("vk-gl-rig-window")
@ExtendWith(GlRigFrameExtension.class)
class PresentCallsTest extends GlSuite {

    private static final int SPLASH_FRAMES = 50;
    private long presentedBefore;

    @BeforeEach
    void count() {
        GlRig.nextFrame();
        presentedBefore += presented();
    }

    @AfterEach
    void restore() {
        GlRig.window().size(GlRig.SIZE, GlRig.SIZE);
        GlRig.backend().setPresentSuppressed(false);
        GLStateManager.setVSyncMode(VSyncMode.ON);
        frames(2);
        Tex.clear(BLUE);
    }

    private long presented() {
        GlRig.backend().awaitPresent();
        return PresentAccess.presented(presenter()) - presentedBefore;
    }

    private static SwapchainPresenter presenter() {
        return GlRigAccess.presenter(GlRig.session());
    }

    private static RenderTargets window() {
        return GlRigAccess.drawTargets(GlRig.session());
    }

    private static long frameNumber() {
        return GlRigAccess.frameNumber(GlRig.session());
    }

    private static void frames(int count) {
        for (int i = 0; i < count; i++) {
            Tex.clear(RED);
            GlRig.nextFrame();
        }
    }

    private static void updateDisplay() throws Exception {
        Tex.clear(RED);
        GLStateManager.updateDisplay(false);
    }

    private interface Calls {
        void run(PresentCallsTest t) throws Exception;
    }

    private static Arguments calls(String name, int presents, int framesRolled, Calls calls) {
        return arguments(name, presents, framesRolled, calls);
    }

    static Stream<Arguments> calls() {
        return Stream.of(
            calls("frames without a draw", 0, 3, _ -> {
                for (int i = 0; i < 3; i++) {
                    GlRig.nextFrame();
                }
            }),
            calls("the end of a frame, then two swaps", 1, 1, _ -> {
                Tex.clear(RED);
                GlRig.endFrame();
                GLStateManager.swapBuffers();
                GLStateManager.swapBuffers();
                GlRig.beginFrame();
            }),
            calls("the end of a frame, then a display update", 1, 1, _ -> {
                Tex.clear(RED);
                GlRig.endFrame();
                GLStateManager.updateDisplay();
                GlRig.beginFrame();
            }),
            calls("three swaps inside a frame", 3, 3, _ -> {
                for (int i = 0; i < 3; i++) {
                    Tex.clear(RED);
                    GLStateManager.swapBuffers();
                }
            }),
            calls("three display updates and three without a draw before them", 3, 3, _ -> {
                for (int i = 0; i < 3; i++) {
                    Tex.clear(RED);
                    GLStateManager.updateDisplay();
                    GLStateManager.updateDisplay();
                }
            }),
            calls("a clear that waits behind a pass on other images", 1, 1, t -> {
                Tex.clear(RED);
                t.draw.target();
                ContextRig.clearBox(0, 0, 1, 1, GREEN);
                assertTrue(GlRig.session().recorder().recorder.commands().hasPendingClear());
                GlRig.nextFrame();
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                ContextRig.assertFramebuffer0(RED, "framebuffer 0");
            }),
            calls("a depth clear alone after a present", 1, 2, _ -> {
                frames(1);
                GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                GlRig.nextFrame();
            }),
            calls("a read alone after a present", 1, 2, _ -> {
                frames(1);
                Tex.readRgba(0, 0, 1, 1);
                GlRig.nextFrame();
            }),
            calls("the last frame after presents were suppressed", 1, 4, t -> {
                GlRig.backend().setPresentSuppressed(true);
                frames(3);
                assertEquals(0L, t.presented());
                GlRig.backend().setPresentSuppressed(false);
                GlRig.nextFrame();
            }),
            calls("the last frame after the window had no area", 2, 5, t -> {
                frames(1);
                GlRig.window().size(0, 0);
                assertEquals(GlRig.SIZE, window().width);
                frames(3);
                assertEquals(1L, t.presented());
                GlRig.window().size(GlRig.SIZE, GlRig.SIZE);
                GlRig.nextFrame();
            }),
            calls("a swap without a context", 0, 0, _ -> {
                Tex.clear(GREEN);
                Worker.run("no context", () -> {
                    GLStateManager.swapBuffers();
                    GLStateManager.updateDisplay(false);
                });
                ContextRig.assertFramebuffer0(GREEN, "framebuffer 0");
            }),
            calls("a shared context's display update", 0, 0, _ -> {
                final RenderTargets display = window();
                Worker.withContext("shared", () -> {
                    assertNotSame(display, window());
                    updateDisplay();
                    ContextRig.assertFramebuffer0(RED, "its own framebuffer 0");
                }).join();
            }),
            calls("a loading checkpoint", 0, 1, _ -> GLSMHooks.LOADING_CHECKPOINT.post(GLSMHooks.loadingCheckpointEvent)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    void theWindowShowsEachDrawnFrameOnce(String name, int presents, int framesRolled, Calls calls) throws Exception {
        final long before = frameNumber();
        calls.run(this);
        assertEquals(presents, presented(), "presented");
        assertEquals(before + framesRolled, frameNumber(), "the number of the frame");
    }

    @Test
    void aShownTextureIsPresentedAndStaysInFramebuffer0WhenItIsNot() {
        final int texture = tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        final int small = tex.texture(GL11.GL_RGBA8, GlRig.SIZE / 2, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        final int fbo = tex.draws(texture);
        Tex.clear(RED);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        assertTrue(GLSMFramebuffer.tryShowTexture(texture));
        GLSMRasterizer.glViewport(0, 0, GlRig.SIZE / 2, GlRig.SIZE);
        assertFalse(GLSMFramebuffer.tryShowTexture(small), "a texture smaller than the window, over the whole viewport");
        GLSMRasterizer.glViewport(0, 0, GlRig.SIZE, GlRig.SIZE);
        ContextRig.assertFramebuffer0(RED, "after the texture was shown");

        GlRig.backend().setPresentSuppressed(true);
        assertTrue(GLSMFramebuffer.tryShowTexture(texture));
        GlRig.nextFrame();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        Tex.clear(GREEN);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        ContextRig.assertFramebuffer0(RED, "after a frame that was not presented");
        GlRig.backend().setPresentSuppressed(false);

        GlRig.nextFrame();
        GlRig.submitAndTakeCounters();
        for (int i = 0; i < 3; i++) {
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            assertTrue(GLSMFramebuffer.tryShowTexture(texture));
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            GlRig.nextFrame();
        }
        assertEquals(0L, GlRig.submitAndTakeCounters()[RecorderCounters.RENDER_PASSES], "a shown texture needs no pass in framebuffer 0");
        assertEquals(4L, presented());

        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        Tex.clear(BLUE);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        assertTrue(GLSMFramebuffer.tryShowTexture(texture));
        GLSMDraws.glFlush();
        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMTextures.glDeleteTextures(texture);
        tex.texture(GL11.GL_TEXTURE_2D);
        ContextRig.assertFramebuffer0(BLUE, "after its texture was deleted");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"nothing", "an idle stencil test", "a viewport", "a scissor", "a stencil function", "a stencil operation", "a logic operation", "a program", "another framebuffer", "a display list", "a shared context", "levels", "another format"})
    void whatChangesAQuadsPixelsKeepsATextureFromBeingShown(String with) throws Exception {
        final int texture = tex.texture(with.equals("another format") ? GL30.GL_RGBA16F : GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        switch (with) {
            case "a viewport" -> GLSMRasterizer.glViewport(0, 0, GlRig.SIZE / 2, GlRig.SIZE);
            case "a scissor" -> Tex.scissor(0, 0, GlRig.SIZE, GlRig.SIZE);
            case "an idle stencil test" -> GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
            case "a stencil function" -> {
                GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
                GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_EQUAL, 1, 1);
            }
            case "a stencil operation" -> {
                GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
                GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_INCR);
            }
            case "a logic operation" -> {
                GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
                GLSMBlend.glLogicOp(GL11.GL_XOR);
            }
            case "a program" -> GLSMPrograms.glUseProgram(programs.color(GREEN));
            case "another framebuffer" -> tex.draws(texture);
            case "a display list" -> GLSMDraws.glNewList(1, GL11.GL_COMPILE);
            case "levels" -> Tex.image(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, GlRig.SIZE / 2, GlRig.SIZE / 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            default -> {}
        }
        if (with.equals("a shared context")) Worker.withContext("shared", () -> assertFalse(GLSMFramebuffer.tryShowTexture(texture))).join();
        else assertEquals(with.equals("nothing") || with.equals("an idle stencil test"), GLSMFramebuffer.tryShowTexture(texture));
        if (with.equals("a display list")) GLSMDraws.glEndList();
    }

    @Test
    void texturesDeletedAfterTheyWereShownAreStillPresentedAndThenDestroyed() {
        final long before = allocationsAfterShowing(1);
        final long shown = presented();
        assertEquals(before, allocationsAfterShowing(20));
        assertEquals(shown + 20L, presented());
    }

    private long allocationsAfterShowing(int textures) {
        for (int i = 0; i < textures; i++) {
            final int texture = tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            final int fbo = tex.draws(texture);
            Tex.clear(GREEN);
            GLSMDraws.glFlush();
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            assertTrue(GLSMFramebuffer.tryShowTexture(texture));
            GLSMTextures.glDeleteTextures(texture);
            GlRig.nextFrame();
        }
        for (int i = 0; i < 3; i++) {
            presented();
            GlRig.settle();
            GlRig.nextFrame();
        }
        return LiveAllocations.count(GlRig.session().device);
    }

    @Test
    void anImageIsGuardedUntilItsBlitWhenTheNextOneIsPresented() throws Exception {
        final int[] textures = new int[2];
        for (int i = 0; i < 2; i++) {
            textures[i] = tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            tex.draws(textures[i]);
            Tex.clear(RED);
        }
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        frames(1);
        presented();
        PresentAccess.withholdImages(presenter());
        assertTrue(GLSMFramebuffer.tryShowTexture(textures[0]));
        GLStateManager.swapBuffers();
        final SwapchainPresenter presenter = presenter();
        final Object first = GlRigAccess.imageBeingPresented(GlRig.session());
        final Thread client = Thread.currentThread();
        final AtomicInteger waits = new AtomicInteger();
        final Worker watcher = Worker.start("watcher", () -> {
            while (PresentAccess.holds(presenter, first)) {
                final boolean waiting = client.getState() == Thread.State.TIMED_WAITING;
                final Object guarded = GlRigAccess.imageBeingPresented(GlRig.session());
                if (!waiting || !PresentAccess.holds(presenter, first)) continue;
                waits.incrementAndGet();
                assertSame(first, guarded);
            }
        });
        assertTrue(GLSMFramebuffer.tryShowTexture(textures[1]));
        GLStateManager.swapBuffers();
        watcher.join();
        assertTrue(waits.get() > 0, "the client did not wait for the first blit");
        PresentAccess.deliverImages(presenter(), () -> frames(1));
    }

    @Test
    void onlyWhatUsesThePresentedImageWaitsForItsBlit() throws Exception {
        final int texture = tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        final int other = tex.draws(tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        final int fbo = tex.draws(texture);
        Tex.clear(RED);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        frames(1);
        presented();
        PresentAccess.withholdImages(presenter());
        assertTrue(GLSMFramebuffer.tryShowTexture(texture));
        GLStateManager.swapBuffers();
        assertTrue(PresentAccess.holdsSource(presenter()));
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, other);
        Tex.clear(GREEN);
        GLSMDraws.glFlush();
        assertTrue(PresentAccess.holdsSource(presenter()), "another image waited for the blit");
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        Tex.clear(GREEN);
        GLSMDraws.glFlush();
        assertFalse(PresentAccess.holdsSource(presenter()), "the presented image was drawn into before its blit");
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        PresentAccess.deliverImages(presenter(), () -> frames(1));
    }

    @Test
    void framebuffer0AndTheDisplayTakeTheWindowsSizeAfterAPresent() {
        final RenderTargets before = window();
        final int generation = GlRig.backend().displayGeneration();
        GlRig.window().size(96, 80);
        assertSame(before, window());
        frames(1);
        assertTrue(GlRig.backend().displayGeneration() > generation);
        assertEquals(List.of(96, 80), List.of(window().width, window().height));
        Tex.clear(GREEN);
        Tex.assertAll(GREEN, Tex.readRgba(0, 0, 96, 80), "the new size");
    }

    @Test
    void aLoadingScreenWithoutAnAreaGivesItsCommandBuffersBack() throws Exception {
        Worker.runWithDisplayContext("splash", () -> {
            updateDisplay();
            GlRig.window().size(0, 0);
            final long before = frameNumber();
            for (int i = 0; i < 100; i++) {
                updateDisplay();
            }
            assertEquals(before + 100L, frameNumber());
        });
        assertEquals(1L, presented());
    }

    @Test
    void aNewSizeReachesTheNextFrameOfTheSplashScreen() throws Exception {
        Worker.runWithDisplayContext("splash", () -> {
            updateDisplay();
            GlRig.window().size(96, 80);
            Tex.clear(RED);
            assertEquals(96, window().width);
        });
    }

    @Test
    void aHiddenWindowHoldsNoFrame() {
        SDLVideo.SDL_HideWindow(GlRig.window().handle);
        try {
            final long start = System.nanoTime();
            frames(10);
            assertTrue(System.nanoTime() - start < 3_000_000_000L, "10 frames took " + (System.nanoTime() - start) / 1_000_000L + " ms");
        } finally {
            SDLVideo.SDL_ShowWindow(GlRig.window().handle);
            SDLVideo.SDL_SyncWindow(GlRig.window().handle);
        }
        final long shown = presented();
        frames(10);
        assertTrue(presented() > shown);
    }

    @Test
    void aSecondWindowIsRefused() {
        final RigWindow window = GlRig.window();
        assertThrows(IllegalStateException.class, () -> GlRig.session().openWindow(window, window.handle));
    }

    @Test
    void aLostSurfaceIsReplaced() {
        frames(1);
        assertEquals(1L, presented());
        final SwapchainPresenter old = presenter();
        PresentAccess.loseSurface(old);
        frames(5);
        assertNotSame(old, presenter());
        presentedBefore = 0L;
        assertEquals(4L, presented());
    }

    private static void presentAgain() {
        for (final long end = System.nanoTime() + 10_000_000_000L; presenter() == null; frames(1)) {
            assertTrue(System.nanoTime() < end, "there is no new surface");
        }
    }

    @Test
    void aWindowThatGetsNoSurfaceIsAskedAgainOnceInAWhile() {
        Tex.clear(RED);
        PresentAccess.loseSurface(presenter());
        final RigWindow window = GlRig.window();
        window.brokenTasks = 0;
        window.broken = true;
        try {
            for (int i = 0; i < 20; i++) {
                GlRig.nextFrame();
                Tex.clear(RED);
            }
        } finally {
            window.broken = false;
        }
        assertTrue(window.brokenTasks >= 1 && window.brokenTasks <= 3, "asked " + window.brokenTasks + " times");
        presentAgain();
        presentedBefore = 0L;
        final long shown = presented();
        frames(1);
        assertEquals(shown + 1L, presented());
    }

    @Test
    void theSplashScreenGoesOnWhileTheWindowsThreadIsBusy() throws Exception {
        Worker.runWithDisplayContext("splash", () -> {
            Tex.clear(RED);
            PresentAccess.loseSurface(presenter());
            final long start = System.nanoTime();
            for (int i = 0; i < 5; i++) {
                updateDisplay();
            }
            assertTrue(System.nanoTime() - start < 900_000_000L, "waited for the window");
        });
        GlRig.backend().pumpDisplayMessages();
        presentAgain();
    }

    @Test
    void everyVsyncModeOfTheSurfacePresents() {
        int frames = 0;
        for (VSyncMode mode : VSyncMode.values()) {
            if (!GLStateManager.supportsVSyncMode(mode)) continue;
            GLStateManager.setVSyncMode(mode);
            assertEquals(mode, GLStateManager.getEffectiveVSyncMode());
            frames(5);
            frames += 5;
            GlRig.backend().awaitPresent();
            assertTrue(PresentAccess.showsIn(presenter(), mode), mode + " is not what the swapchain shows");
        }
        assertEquals(frames, presented());
    }

    @Test
    void withoutVsyncTheGameLoopsFramesAloneAreSkipped() {
        assumeTrue(GLStateManager.supportsVSyncMode(VSyncMode.OFF));
        final int texture = tex.texture(GL11.GL_RGBA8, GlRig.SIZE, GlRig.SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        final int fbo = tex.draws(texture);
        Tex.clear(RED);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLStateManager.setVSyncMode(VSyncMode.OFF);
        frames(1);
        assertEquals(1L, presented());
        assertTrue(PresentAccess.hasNextImage(presenter()), "the next frame has to wait for an image");
        PresentAccess.withholdImages(presenter());
        PresentAccess.presentedJustNow(presenter());
        try {
            frames(1);
            final Object held = GlRigAccess.imageBeingPresented(GlRig.session());
            for (int i = 0; i < 3; i++) {
                assertTrue(GLSMFramebuffer.tryShowTexture(texture));
                GLStateManager.allowPresentSkip();
                GlRig.nextFrame();
            }
            assertTrue(PresentAccess.holds(presenter(), held), "a frame waited for the display");
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            Tex.assertAll(RED, Tex.readRgba(0, 0, GlRig.SIZE, GlRig.SIZE), "a texture whose frame was skipped");
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            Tex.clear(GREEN);
            ContextRig.assertFramebuffer0(GREEN, "framebuffer 0 after skipped frames");

            assertTrue(GLSMFramebuffer.tryShowTexture(texture));
            GlRig.nextFrame();
            assertNotSame(held, GlRigAccess.imageBeingPresented(GlRig.session()), "a loading picture was skipped");
        } finally {
            PresentAccess.deliverImages(presenter(), () -> frames(1));
        }
    }

    @Test
    void thePacerSeesHowLongTheDisplayBlocked() {
        final RenderBackend.GateSample sample = new RenderBackend.GateSample();
        frames(11);
        GlRig.backend().readGateSample(sample);
        final long start = System.nanoTime();
        GlRig.backend().awaitPresent();
        final long end = System.nanoTime();
        GlRig.backend().readGateSample(sample);
        assertTrue(sample.durationNanos > 0L && sample.durationNanos <= end - start, sample.durationNanos + " of " + (end - start) + " ns");
        assertTrue(sample.endNanos > start && sample.endNanos <= end);
    }

    @Test
    void theSplashScreenPresentsWhileTheMainThreadLoads() throws Exception {
        final CountDownLatch loaded = new CountDownLatch(1);
        final Worker loader = Worker.withContext("loads", () -> {
            for (int i = 0; i < SPLASH_FRAMES; i++) {
                GLSMTextures.glDeleteTextures(new Tex().target(GL11.GL_RGBA8, 64, 64));
            }
            loaded.countDown();
        });
        Worker.runWithDisplayContext("splash", () -> {
            for (int i = 0; i < SPLASH_FRAMES; i++) {
                updateDisplay();
            }
            ContextRig.await(loaded, "the loader");
            Tex.clear(GREEN);
            GLSMDraws.glFlush();
        });
        loader.join();
        assertEquals(SPLASH_FRAMES, presented());
        ContextRig.assertFramebuffer0(GREEN, "what the splash screen drew last");
        GlRig.nextFrame();
        assertEquals(SPLASH_FRAMES + 1L, presented());
    }
}
