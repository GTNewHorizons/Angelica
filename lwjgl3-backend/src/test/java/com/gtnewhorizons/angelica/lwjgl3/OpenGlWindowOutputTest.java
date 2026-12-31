package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.Platform;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("gl-window")
class OpenGlWindowOutputTest {

    private static final int W = 320;
    private static final int H = 240;
    private static final int OPAQUE = 0xFF000000;
    private static final int[] CORNERS = { 0x0000FF, 0x00FF00, 0xFF0000, 0x808080 };
    private static final int[] OTHER_CORNERS = { 0x00FFFF, 0xFFFF00, 0x000000, 0xFFFFFF };
    private static final int ROUNDS = 50;
    private static final int LOAD_SIZE = 4096;
    private static final int LOAD_COPIES = 20;

    private long gameWindow;
    private long gameContext;
    private long shareWindow;
    private long shareContext;
    private long window;
    private SdlWindowState state;
    private OpenGlWindowOutput output;

    @Test
    void showsTheLatestTextureInAWindowOfAnySizeAndClosesWhileACopyRuns() throws Exception {
        createContextsAsLwjgl3ifyDoes();
        MainStartOnFirstThread.play(() -> {
            check(SDLVideo.SDL_GL_MakeCurrent(gameWindow, gameContext));
            GL.createCapabilities();
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, GL30C.glGenFramebuffers());
            open();
            final int texture = texture(2, CORNERS);
            assertArrayEquals(CORNERS, shown(texture));
            present(texture, 2);
            GL11C.glDeleteTextures(texture);
            assertEquals(texture, texture(2, OTHER_CORNERS), "the driver did not use the name again");
            assertArrayEquals(OTHER_CORNERS, shown(texture));

            final int oldWidth = state.width;
            MainThreadExec.runOnMainThread(() -> check(SDLVideo.SDL_SetWindowSize(window, W * 2, H * 2)));
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (state.width != oldWidth * 2 || !Arrays.equals(OTHER_CORNERS, shown(texture))) {
                assertTrue(System.nanoTime() < deadline, () -> "the window is " + state.width + "x" + state.height);
                MainThreadExec.runOnMainThread(SDLEvents::SDL_PumpEvents);
                state.poll();
            }

            final int source = texture(LOAD_SIZE, null);
            final int loaded = texture(LOAD_SIZE, null);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, source, 0);
            for (int i = 0; i < ROUNDS; i++) {
                for (int j = 0; j < LOAD_COPIES; j++) GL11C.glCopyTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, 0, LOAD_SIZE, LOAD_SIZE);
                present(loaded, LOAD_SIZE);
                output.close();
                MainThreadExec.runOnMainThread(() -> { SDLVideo.SDL_DestroyWindow(window); });
                open();
            }
            assertArrayEquals(OTHER_CORNERS, shown(texture));
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            return null;
        });
    }

    private void createContextsAsLwjgl3ifyDoes() {
        Configuration.OPENGL_EXPLICIT_INIT.set(true);
        if (Platform.get() == Platform.LINUX) SDLHints.SDL_SetHint(SDLHints.SDL_HINT_VIDEO_FORCE_EGL, "1");
        SDLHints.SDL_SetHint(SDLHints.SDL_HINT_MAC_OPENGL_ASYNC_DISPATCH, "1");
        check(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO));
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, 3);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION, 3);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_CONTEXT_PROFILE_CORE);
        SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_SHARE_WITH_CURRENT_CONTEXT, 1);
        gameWindow = SDLVideo.SDL_CreateWindow("game", W, H, SDLVideo.SDL_WINDOW_OPENGL);
        gameContext = SDLVideo.SDL_GL_CreateContext(gameWindow);
        shareWindow = SDLVideo.SDL_CreateWindow("share", 1, 1, SDLVideo.SDL_WINDOW_OPENGL | SDLVideo.SDL_WINDOW_HIDDEN);
        shareContext = SDLVideo.SDL_GL_CreateContext(shareWindow);
        GL.create(SDLVideo::SDL_GL_GetProcAddress);
        check(SDLVideo.SDL_GL_MakeCurrent(shareWindow, 0L));
    }

    private void open() {
        MainThreadExec.runOnMainThread(() -> { window = SDLVideo.SDL_CreateWindow("extra", W, H, SDLVideo.SDL_WINDOW_OPENGL); });
        state = new SdlWindowState(window);
        output = new OpenGlWindowOutput(window, shareWindow, shareContext);
    }

    private void present(int texture, int size) {
        output.present(texture, size, size, state.width, state.height);
        assertEquals(gameContext, SDLVideo.SDL_GL_GetCurrentContext());
    }

    private int[] shown(int texture) {
        GL11C.glFinish();
        check(SDLVideo.SDL_GL_MakeCurrent(window, output.context));
        OpenGlWindowOutput.copy(texture, 2, 2, state.width, state.height);
        final int framebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
        final int[] colors = new int[CORNERS.length];
        for (int i = 0; i < colors.length; i++) {
            final int[] pixel = new int[1];
            GL11C.glReadPixels(state.width * (1 + i % 2 * 6) / 8, state.height * (1 + i / 2 * 6) / 8, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixel);
            colors[i] = pixel[0] - OPAQUE;
        }
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
        check(SDLVideo.SDL_GL_SwapWindow(window));
        check(SDLVideo.SDL_GL_MakeCurrent(gameWindow, gameContext));
        return colors;
    }

    private static int texture(int size, int[] pixels) {
        final int texture = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, size, size, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
        return texture;
    }

    private static void check(boolean succeeded) {
        assertTrue(succeeded, SDLError::SDL_GetError);
    }
}
