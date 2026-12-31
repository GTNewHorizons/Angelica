package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class VkRigContextTeardownTest extends GlSuite {

    private static final int S = GlRig.SIZE;
    private static final int FRAMES = 20;

    @BeforeEach
    void setUp() {
        GlRig.nextFrame();
        assertAlone("another context is counted");
    }

    private static void assertAlone(String what) {
        assertTrue(GlRigAccess.isAlone(GlRig.session()), what);
    }

    @Test
    void aReleaseSubmitsWhatTheThreadRecorded() throws Exception {
        final Draw.Target target = draw.target(GL11.GL_RGBA8, S, S);
        Tex.clear(BLUE);
        GLSMDraws.glFinish();
        final Drawable drawable = ContextRig.shared("releases");
        final CountDownLatch released = new CountDownLatch(1);
        final CountDownLatch read = new CountDownLatch(1);
        final Worker worker = Worker.start("releases", () -> {
            Worker.current(drawable, () -> {
                target.bind();
                Tex.clear(RED);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            });
            released.countDown();
            ContextRig.await(read, "the reader");
        });
        try {
            ContextRig.await(released, "the release");
            Tex.assertAll(RED, Tex.rgbaOf(target.color(), 0, S, S), "cleared before the release");
        } finally {
            read.countDown();
            worker.join();
        }
    }

    @Test
    void theContextOfAThreadThatDiedGoesToTheNextOneWithItsWork() throws Exception {
        final byte[] data = Buf.pattern(64, 3);
        final int source = buf.filled(Buf.direct(data));
        final int target = buf.gen();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, target);
        final int access = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        GLSMBuffers.glBufferStorage(GL15.GL_ARRAY_BUFFER, 64L, access);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(GL15.GL_ARRAY_BUFFER, 0L, 64L, access);
        final Drawable drawable = ContextRig.shared("dies");
        try {
            TestThreads.run("dies", () -> {
                GLStateManager.makeCurrent(drawable);
                Tex.clear(BLUE);
                ContextRig.clearBox(2, 1, 3, 4, RED);
                Buf.copy(source, 0L, target, 0L, 64L);
            });
            GLStateManager.makeCurrent(drawable);
            final long fence = SyncRig.fence();
            assertTrue(SyncRig.waitFlushing(fence), "the fence was not signaled");
            GLSMBuffers.glDeleteSync(fence);
            assertArrayEquals(data, Buf.bytes(mapped), "a fence of the context did not cover the dead thread's copy");
            Tex.assertTexels(S, box(2, 1, 3, 4, RED, (_, _) -> BLUE), ContextRig.framebuffer0(), "the dead thread's clears");
            GLStateManager.releaseContext(drawable);
        } finally {
            GLStateManager.makeCurrent(Display.getDrawable());
        }
        GlRig.nextFrame();
        assertAlone("the context still counts");
    }

    private static int counted() {
        return Reflect.get(GlRig.session().recorders, "sharedContexts");
    }

    private static void use(Drawable drawable) throws InterruptedException {
        Worker.run("uses it", () -> Worker.current(drawable, () -> Tex.clear(RED)));
    }

    private static Arguments scene(String name, int left, int nextFrame, TestThreads.Body body) {
        return arguments(name, left, nextFrame, body);
    }

    static Stream<Arguments> scenes() {
        return Stream.of(
            scene("current twice", 1, 0, () -> {
                final Drawable drawable = ContextRig.shared("twice");
                use(drawable);
                use(drawable);
            }),
            scene("its thread died", 1, 0, () -> {
                final Drawable drawable = ContextRig.shared("dies");
                TestThreads.run("dies", () -> {
                    GLStateManager.makeCurrent(drawable);
                    Tex.clear(RED);
                });
                assertFalse(GlRigAccess.isAlone(GlRig.session()));
            }),
            scene("kept while the game loads", 1, 0, () -> ContextRig.duringSplash(() -> {
                final Drawable drawable = ContextRig.shared("new");
                assertEquals(1, counted(), "while it is created");
                use(drawable);
                GlRig.nextFrame();
            })),
            scene("never announced", 1, 0, () -> use(Worker.drawable("unannounced"))),
            scene("one of two was current when the frame ends", 1, 1, () -> {
                use(ContextRig.shared("current"));
                ContextRig.shared("unused");
                GlRig.nextFrame();
                GlRig.nextFrame();
            }),
            scene("back after it was retired, beside a new one", 2, 1, () -> {
                final Drawable back = ContextRig.shared("back");
                use(back);
                GlRig.nextFrame();
                assertEquals(0, counted());
                ContextRig.shared("new");
                use(back);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenes")
    void aSharedContextCountsOnceUntilItIsRetired(String name, int left, int nextFrame, TestThreads.Body body) throws Throwable {
        body.run();
        assertEquals(left, counted());
        GlRig.nextFrame();
        assertEquals(nextFrame, counted(), "after the next frame");
    }

    @Test
    void onlyTheContextThatIsCurrentIsReleasedAndAFailedSwitchKeepsIt() throws InterruptedException {
        final Drawable first = ContextRig.shared("first");
        final Drawable second = ContextRig.shared("second");
        Worker.run("switches", () -> {
            GLStateManager.makeCurrent(first);
            Tex.clear(RED);
            final long recording = GlRig.session().recorder().recorder.epochs().openEpoch();
            GLStateManager.makeCurrent(first);
            assertEquals(recording, GlRig.session().recorder().recorder.epochs().openEpoch(), "the current context was made current again, and the recording ended");
            final Object queries = Reflect.get(GlRig.session(), "queries");
            Reflect.set(GlRig.session(), "queries", null);
            try {
                assertThrows(NullPointerException.class, () -> GLStateManager.makeCurrent(second));
            } finally {
                Reflect.set(GlRig.session(), "queries", queries);
            }
            assertTrue(GLStateManager.isCurrent(first), "a failed switch released the first context");
            GLStateManager.makeCurrent(second);
            GlRig.backend().handleReleaseContext(first);
            assertTrue(GLStateManager.isCurrent(second), "releasing the first context released the second");
            GlRig.backend().onRenderThreadReleased(Thread.currentThread());
            assertFalse(GLStateManager.isCurrent(second), "the context is still current after its thread released it");
            GLStateManager.releaseContext(second);
        });
    }

    private static void column(int i, int color) {
        Draw.fixedQuad(-1f + 2f * i * 3 / S, -1f, -1f + 2f * (i * 3 + 2) / S, 1f, 0f, color);
    }

    private static void assertColumns(int color, int[] texels, String what) {
        Tex.assertTexels(S, (x, _) -> x < FRAMES * 3 && x % 3 != 2 ? color : BLUE, texels, what);
    }

    private static int row(int i) {
        return rgba(i * 12, 255 - i * 12, 100, 255);
    }

    @Test
    void theLoadingScreenHandsTheDisplayBackAndTheSplashEnds() throws Exception {
        final Draw.Target picture = draw.target(GL11.GL_RGBA8, S, S);
        final int texture = tex.black(GL11.GL_RGBA8, 8, FRAMES);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        final Drawable own = ContextRig.shared("loading");
        final CyclicBarrier round = new CyclicBarrier(2);
        ContextRig.duringSplash(() -> {
            final Drawable display = Display.getDrawable();
            GLStateManager.releaseContext(display);
            try {
                GLStateManager.makeCurrent(own);
                final Worker splash = Worker.start("splash", () -> Worker.current(display, () -> {
                    Tex.clear(BLUE);
                    for (int i = 0; i < FRAMES; i++) {
                        round.await(ContextRig.SECONDS, TimeUnit.SECONDS);
                        column(i, GREEN);
                        GLStateManager.updateDisplay(false);
                    }
                }));
                picture.bind();
                Tex.clear(BLUE);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                for (int i = 0; i < FRAMES; i++) {
                    round.await(ContextRig.SECONDS, TimeUnit.SECONDS);
                    final int color = row(i);
                    GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, i, 8, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Buf.words(Tex.texels(8, 1, (_, _) -> color)));
                    column(i, RED);
                }
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                splash.join();
                assertFalse(GLStateManager.isSplashComplete(), "before the display context is back");
            } finally {
                GLStateManager.releaseContext(own);
                GLStateManager.makeCurrent(display);
            }
            assertTrue(GLStateManager.isSplashComplete(), "the splash did not end");
        });
        assertColumns(GREEN, ContextRig.framebuffer0(), "the loading screen's");
        assertColumns(RED, Tex.rgbaOf(picture.color(), 0, S, S), "the main thread's");
        Tex.assertTexels(8, (_, y) -> row(y), Tex.rgbaOf(texture, 0, 8, FRAMES), "the upload");
        GlRig.nextFrame();
        assertAlone("the main thread's loading context still counts");
    }

    @Test
    void aContextThatAWorkerKeepsOutlivesTheFramesOfTheMainThread() throws Exception {
        final Drawable drawable = ContextRig.shared("kept");
        final CyclicBarrier frame = new CyclicBarrier(2);
        final CountDownLatch looked = new CountDownLatch(1);
        Tex.clear(BLUE);
        final Worker worker = Worker.start("kept", () -> Worker.current(drawable, () -> {
            Tex.clear(BLUE);
            for (int i = 0; i < FRAMES; i++) {
                frame.await(ContextRig.SECONDS, TimeUnit.SECONDS);
                ContextRig.clearBox(i * 3, 0, 2, S, RED);
            }
            assertColumns(RED, ContextRig.framebuffer0(), "the worker's");
            ContextRig.await(looked, "the main thread's last frame");
        }));
        try {
            for (int i = 0; i < FRAMES; i++) {
                frame.await(ContextRig.SECONDS, TimeUnit.SECONDS);
                ContextRig.clearBox(i * 3, 0, 2, S, GREEN);
                GlRig.nextFrame();
                assertFalse(GlRigAccess.isAlone(GlRig.session()), "the worker's context stopped counting in frame " + i);
            }
        } finally {
            looked.countDown();
            worker.join();
        }
        assertColumns(GREEN, ContextRig.framebuffer0(), "the main thread's");
    }
}
