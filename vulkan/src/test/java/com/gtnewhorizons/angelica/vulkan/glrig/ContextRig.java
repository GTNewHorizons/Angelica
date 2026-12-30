package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.lwjgl.opengl.Drawable;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class ContextRig {

    static final long SECONDS = 10L;

    private ContextRig() {}

    static Drawable shared(String name) {
        GlRig.session().sharedContextCreated();
        return Worker.drawable(name);
    }

    static void await(CountDownLatch latch, String what) throws InterruptedException {
        assertTrue(latch.await(SECONDS, TimeUnit.SECONDS), "timed out waiting for " + what);
    }

    static void clearBox(int x, int y, int width, int height, int color) {
        Tex.scissor(x, y, width, height);
        Tex.clear(color);
        Tex.noScissor();
    }

    static int[] framebuffer0() {
        return Tex.readRgba(0, 0, GlRig.SIZE, GlRig.SIZE);
    }

    static void assertFramebuffer0(int color, String what) {
        Tex.assertAll(color, framebuffer0(), what);
    }

    static void duringSplash(TestThreads.Body body) throws Exception {
        final Thread holder = GLStateManager.getDrawableGLHolder();
        final Object drawable = Reflect.getStatic(GLStateManager.class, "drawableGL");
        final Object releaser = Reflect.getStatic(GLStateManager.class, "splashDisplayReleaser");
        final Object seed = Reflect.getStatic(GLStateManager.class, "stateSeedPending");
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Reflect.setStatic(GLStateManager.class, "splashComplete", false);
        try {
            body.run();
        } catch (Exception | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new AssertionError(t);
        } finally {
            Reflect.setStatic(GLStateManager.class, "splashComplete", true);
            GLStateManager.setDrawableGLHolder(holder);
            Reflect.setStatic(GLStateManager.class, "drawableGL", drawable);
            Reflect.setStatic(GLStateManager.class, "splashDisplayReleaser", releaser);
            Reflect.setStatic(GLStateManager.class, "stateSeedPending", seed);
        }
    }
}
