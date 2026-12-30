package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import me.eigenraven.lwjgl3ify.api.DisplayEvents;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;
import org.lwjglx.opengl.Display;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Lwjgl3ifyWindowTest {

    @BeforeAll
    static void video() {
        SDLHints.SDL_SetHint(SDLHints.SDL_HINT_VIDEO_DRIVER, "dummy");
        assertTrue(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO), () -> "SDL_Init failed: " + SDLError.SDL_GetError());
    }

    @AfterAll
    static void quit() {
        SDLInit.SDL_Quit();
        SDLHints.SDL_ResetHint(SDLHints.SDL_HINT_VIDEO_DRIVER);
    }

    @BeforeEach
    void reset() {
        Display.reset();
    }

    private static String size(Lwjgl3ifyWindow window) {
        return window.width() + " x " + window.height();
    }

    private static Lwjgl3ifyWindow open() {
        Display.create(null, null, 0L);
        return new Lwjgl3ifyWindow(Display.getWindow());
    }

    @Test
    void theSizeIsKnownWhileTheWindowIsBeingCreated() throws Exception {
        final List<String> sizes = new ArrayList<>();
        DisplayEvents.addPostWindowCreateListener(ctx -> sizes.add(size(new Lwjgl3ifyWindow(ctx.window()))));
        MainStartOnFirstThread.play(() -> {
            Display.create(null, null, 0L);
            Display.destroy();
            return null;
        });
        assertEquals(List.of("320 x 240"), sizes);
    }

    @Test
    void theWindowsThreadDoesNotWaitForDisplaysLock() throws Exception {
        MainStartOnFirstThread.play(() -> {
            final Lwjgl3ifyWindow window = open();
            final List<String> sizes = new ArrayList<>();
            final CountDownLatch answered = new CountDownLatch(1);
            synchronized (Display.class) {
                MainStartOnFirstThread.instance().execute(() -> {
                    sizes.add(size(window));
                    answered.countDown();
                });
                assertTrue(answered.await(10, TimeUnit.SECONDS), "the window's thread waits for the client's lock");
            }
            Display.destroy();
            assertEquals(List.of("320 x 240"), sizes);
            return null;
        });
    }

    @Test
    void otherThreadsAskDisplay() throws Exception {
        MainStartOnFirstThread.play(() -> {
            final Lwjgl3ifyWindow window = open();
            Display.destroy();
            assertEquals("320 x 240", size(window));
            return null;
        });
    }

    @Test
    void aTaskRunsAtOnceOnTheWindowsThreadAndThereFromEveryOther() throws Exception {
        MainStartOnFirstThread.play(() -> {
            final Lwjgl3ifyWindow window = new Lwjgl3ifyWindow(0L);
            final List<Thread> ran = new ArrayList<>();
            MainThreadExec.runOnMainThread(() -> {
                window.thread().execute(() -> ran.add(Thread.currentThread()));
                assertEquals(1, ran.size(), "it was queued");
            });
            window.thread().execute(() -> ran.add(Thread.currentThread()));
            MainThreadExec.runOnMainThread(() -> {});
            assertEquals(2, ran.size());
            assertSame(ran.get(0), ran.get(1));
            assertNotEquals(Thread.currentThread(), ran.get(0));
            return null;
        });
    }
}
