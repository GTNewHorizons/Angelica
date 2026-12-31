package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.window.LogLines;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class ContextThreadsTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int S = GlRig.SIZE;
    private static final int ROUNDS = 64;

    private static void assertBox(int x, int y, int width, int height, int inside, int outside, String what) {
        Tex.assertTexels(S, box(x, y, width, height, inside, (_, _) -> outside), ContextRig.framebuffer0(), what);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"clear", "clear of a framebuffer object", "draw"})
    void aCallWithoutAContextChangesNothingAndTheThreadsNextOneCounts(String what) throws InterruptedException {
        if (!what.equals("clear")) draw.target(GL11.GL_RGBA8, S, S);
        final int program = programs.color(RED);
        draw.array(2, -1f, -1f, 3f, -1f, -1f, 3f);
        Tex.clear(GREEN);
        GLSMDraws.glFinish();
        GLSMBlend.glClearColor(1f, 0f, 0f, 1f);
        final Drawable later = ContextRig.shared("later");
        Worker.run("calls", () -> {
            try {
                if (what.equals("draw")) GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                else GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GLSMDraws.glFlush();
            } catch (IllegalStateException _) {
            }
            Worker.current(later, () -> {
                Tex.clear(BLUE);
                draw.array(2, -1f, -1f, 3f, -1f, -1f, 3f);
                GLSMRasterizer.glViewport(0, 0, S, S);
                GLSMPrograms.glUseProgram(program);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                ContextRig.assertFramebuffer0(RED, "with a context");
            });
        });
        GlRig.nextFrame();
        ContextRig.assertFramebuffer0(GREEN, "without a context");
    }

    private static void drawInFog(Draw.Target target, int color, CyclicBarrier round) throws Exception {
        target.bind();
        GLSMEnable.glEnable(GL11.GL_FOG);
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GLSMFog.glFogf(GL11.GL_FOG_START, -2f);
        GLSMFog.glFogf(GL11.GL_FOG_END, -1f);
        GLSMFog.glFog(GL11.GL_FOG_COLOR, floats((color & 0xFF) / 255f, (color >>> 8 & 0xFF) / 255f, (color >>> 16 & 0xFF) / 255f, 1f));
        for (int row = 0; row < ROUNDS; row++) {
            round.await(ContextRig.SECONDS, TimeUnit.SECONDS);
            Draw.fixedQuad(-1f, -1f + 2f * row / ROUNDS, 1f, -1f + 2f * (row + 1) / ROUNDS, 0f, WHITE);
        }
        Tex.assertAll(color, target.read(), "in its own fog");
        GLSMFramebuffer.glBindFramebuffer(FBO, 0);
    }

    @Test
    void eachThreadHasItsUniformsInAProgramThatBothUse() throws Exception {
        final CyclicBarrier round = new CyclicBarrier(2);
        final Draw.Target first = draw.target(GL11.GL_RGBA8, 1, ROUNDS);
        final Draw.Target second = draw.target(GL11.GL_RGBA8, 1, ROUNDS);
        ContextRig.duringSplash(() -> {
            final Worker other = Worker.withContext("red fog", () -> drawInFog(first, RED, round));
            Worker.withContext("green fog", () -> drawInFog(second, GREEN, round)).join();
            other.join();
        });
    }

    @ParameterizedTest(name = "display drawable: {0}")
    @ValueSource(booleans = {true, false})
    void framebuffer0AndTheStateGoWithTheDrawable(boolean display) throws Exception {
        final Drawable drawable = display ? Display.getDrawable() : ContextRig.shared("handed over");
        final Tex.Texel expected = box(1, 1, 2, 2, GREEN, box(10, 10, 8, 8, RED, (_, _) -> BLUE));
        try {
            GLStateManager.makeCurrent(drawable);
            Tex.clear(BLUE);
            ContextRig.clearBox(10, 10, 8, 8, RED);
            Tex.scissor(1, 1, 2, 2);
            GLSMBlend.glClearColor(0f, 1f, 0f, 1f);
            GLStateManager.releaseContext(drawable);
            Worker.run("takes it", () -> Worker.current(drawable, () -> {
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                Tex.noScissor();
                Tex.assertTexels(S, expected, ContextRig.framebuffer0(), "on the other thread");
            }));
            GLStateManager.makeCurrent(drawable);
            Tex.assertTexels(S, expected, ContextRig.framebuffer0(), "back again");
        } finally {
            if (!display) GLStateManager.releaseContext(drawable);
            GLStateManager.makeCurrent(Display.getDrawable());
        }
    }

    @Test
    void aThreadThatReleasedItsContextGoesOnInAnother() throws Exception {
        final Drawable gone = ContextRig.shared("gone");
        final Drawable next = ContextRig.shared("next");
        Worker.run("releases", () -> {
            GLStateManager.makeCurrent(gone);
            Tex.clear(RED);
            GLStateManager.releaseContext(gone);
            assertSame(GLStateManager.primaryContext(), GLStateManager.ctx(), "the state of a thread without a context");
            assertThrows(IllegalStateException.class, () -> GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT));
            Worker.current(next, () -> {
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                ContextRig.assertFramebuffer0(0, "cleared with its own clear color");
            });
        });
    }

    @Test
    void aThreadThatWaitsForTheDrawLockHasSubmittedItsUpload() throws Throwable {
        final ReentrantLock lock = Reflect.getStatic(GLStateManager.class, "DRAW_LOCK");
        final int texture = tex.texture(GL11.GL_LUMINANCE8_ALPHA8, 4, 4, GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, new int[8]);
        final int program = programs.color(RED);
        GLSMDraws.glFlush();
        final byte[] uploaded = Buf.pattern(32, 5);
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch written = new CountDownLatch(1);
        final List<String> warnings = LogLines.of(Level.WARN, () -> ContextRig.duringSplash(() -> {
            final Worker drawer = Worker.withContext("draws", () -> {
                draw.array(2, -1f, -1f, 3f, -1f, -1f, 3f);
                GLSMPrograms.glUseProgram(program);
                tex.fbo(FBO, C0, texture);
                GLSMDraws.glFlush();
                ready.countDown();
                ContextRig.await(written, "the upload");
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                assertEquals(GL30.GL_INVALID_FRAMEBUFFER_OPERATION, GlState.takeError());
                GLSMFramebuffer.glBindFramebuffer(FBO, 0);
            });
            try {
                ContextRig.await(ready, "the other thread");
                GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 4, 4, GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, Buf.direct(uploaded));
                written.countDown();
                final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(ContextRig.SECONDS);
                while (!lock.isLocked() && System.nanoTime() < end) {
                    Thread.onSpinWait();
                }
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            } finally {
                written.countDown();
                drawer.join();
            }
        }));
        assertEquals(List.of(), warnings);
        assertArrayEquals(uploaded, Tex.level(T2D, texture, 0, GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, 32));
    }

    private static boolean isComplete(long point) {
        return GlRig.session().recorders.timeline().isComplete(point);
    }

    private static void assertFenceWaitsFor(long copies) {
        assertFalse(isComplete(copies), "the copies ended too early to prove anything");
        final long fence = SyncRig.fence();
        assertTrue(SyncRig.waitFlushing(fence), "the fence was not signaled");
        GLSMBuffers.glDeleteSync(fence);
        assertTrue(isComplete(copies), "the fence was signaled before the copies ended");
    }

    @Test
    void aFenceOnTheNextThreadIsNotSignaledBeforeTheCopyEnds() throws Exception {
        SyncRig.longCopies(buf);
        Worker.runWithDisplayContext("next thread", () -> assertFenceWaitsFor(GlRig.session().recorders.submittedPoint()));
    }

    @Test
    void aWaitSyncStaysWithItsContextWhenItsThreadDrawsInAnother() throws Exception {
        final Drawable waiting = ContextRig.shared("waits");
        final Drawable elsewhere = ContextRig.shared("elsewhere");
        final CountDownLatch drawn = new CountDownLatch(1);
        final CountDownLatch checked = new CountDownLatch(1);
        Worker.run("draws before the copies", () -> Worker.current(elsewhere, () -> Tex.clear(BLUE)));
        SyncRig.longCopies(buf);
        final long fence = SyncRig.fence();
        GLSMDraws.glFlush();
        final long copies = GlRig.session().recorders.submittedPoint();
        final Worker worker = Worker.start("waits", () -> {
            Worker.current(waiting, () -> GLSMBuffers.glWaitSync(fence, 0, GL32.GL_TIMEOUT_IGNORED));
            Worker.current(elsewhere, () -> {
                Tex.clear(RED);
                drawn.countDown();
                ContextRig.await(checked, "the context that waited");
                ContextRig.assertFramebuffer0(RED, "drawn elsewhere");
            });
        });
        ContextRig.await(drawn, "the draw elsewhere");
        try {
            Worker.run("takes it", () -> Worker.current(waiting, () -> assertFenceWaitsFor(copies)));
        } finally {
            checked.countDown();
            worker.join();
            GLSMBuffers.glDeleteSync(fence);
        }
    }

    @Test
    void aSwitchWithoutAReleaseLeavesTheFirstContextFreeForAnotherThread() throws Exception {
        final Drawable first = ContextRig.shared("first");
        final Drawable second = ContextRig.shared("second");
        final CountDownLatch switched = new CountDownLatch(1);
        final CountDownLatch taken = new CountDownLatch(1);
        final Worker worker = Worker.start("switches", () -> {
            GLStateManager.makeCurrent(first);
            Tex.clear(BLUE);
            ContextRig.clearBox(2, 1, 3, 4, RED);
            Worker.current(second, () -> {
                switched.countDown();
                ContextRig.await(taken, "the other thread");
            });
        });
        ContextRig.await(switched, "the switch");
        try {
            Worker.run("takes the first", () -> Worker.current(first, () -> assertBox(2, 1, 3, 4, RED, BLUE, "the first")));
        } finally {
            taken.countDown();
            worker.join();
        }
    }

    @Test
    void aContextThatIsCurrentOnAnotherThreadIsRefusedAndTheOldOneStays() throws Exception {
        final Drawable taken = ContextRig.shared("taken");
        final Drawable own = ContextRig.shared("own");
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch tried = new CountDownLatch(1);
        final Worker holder = Worker.start("holds", () -> Worker.current(taken, () -> {
            held.countDown();
            ContextRig.await(tried, "the second thread");
        }));
        ContextRig.await(held, "the first thread");
        try {
            Worker.run("second", () -> Worker.current(own, () -> {
                GLSMBlend.glClearColor(0f, 1f, 0f, 1f);
                final String refused = assertThrows(IllegalStateException.class, () -> GLStateManager.makeCurrent(taken)).getMessage();
                assertTrue(refused.contains(taken.toString()) && refused.contains("'holds'"), refused);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                ContextRig.assertFramebuffer0(GREEN, "with the state of the context it had");
            }));
        } finally {
            tried.countDown();
            holder.join();
        }
        Worker.run("third", () -> Worker.current(taken, () -> {}));
    }
}
