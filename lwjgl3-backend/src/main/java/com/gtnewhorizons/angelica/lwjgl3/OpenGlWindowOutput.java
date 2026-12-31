package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Lwjgl3Aware
final class OpenGlWindowOutput implements WindowOutput {

    private final long gameWindow = SDLVideo.SDL_GL_GetCurrentWindow();
    private final long gameContext = SDLVideo.SDL_GL_GetCurrentContext();
    private final boolean sharesSwapInterval = "wayland".equals(SDLVideo.SDL_GetCurrentVideoDriver());
    private final long window;
    long context;

    OpenGlWindowOutput(long window, long shareWindow, long shareContext) {
        if (shareContext == 0L) throw new IllegalStateException("Extra windows need lwjgl3ify's config option sharedContext");
        this.window = window;
        final int gameInterval = swapInterval();
        MainThreadExec.runOnMainThread(() -> createContext(shareWindow, shareContext));
        makeCurrent(window, context);
        // SDL on macOS blocks the calling thread at any swap interval above 0
        SDLVideo.SDL_GL_SetSwapInterval(0);
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, GL30C.glGenFramebuffers());
        GL11C.glColorMask(false, false, false, true);
        GL11C.glClearColor(0f, 0f, 0f, 1f);
        makeCurrent(gameWindow, gameContext);
        // SDL resets the swap interval of every window when it creates an EGL context
        SDLVideo.SDL_GL_SetSwapInterval(gameInterval);
    }

    private void createContext(long shareWindow, long shareContext) {
        makeCurrent(shareWindow, shareContext);
        context = SDLVideo.SDL_GL_CreateContext(window);
        if (context == 0L) throw new IllegalStateException("SDL_GL_CreateContext failed: " + SDLError.SDL_GetError());
        makeCurrent(window, 0L);
    }

    private static void makeCurrent(long window, long context) {
        if (!SDLVideo.SDL_GL_MakeCurrent(window, context)) throw new IllegalStateException("SDL_GL_MakeCurrent failed: " + SDLError.SDL_GetError());
    }

    private static int swapInterval() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long interval = stack.nmalloc(Integer.BYTES, Integer.BYTES);
            SDLVideo.nSDL_GL_GetSwapInterval(interval);
            return MemoryUtil.memGetInt(interval);
        }
    }

    @Override
    public boolean busy() {
        return false;
    }

    @Override
    public void present(int texture, int width, int height, int windowWidth, int windowHeight) {
        final long drawn = flushedFence();
        makeCurrent(window, context);
        final int gameInterval = sharesSwapInterval ? swapInterval() : 0;
        if (gameInterval != 0) SDLVideo.SDL_GL_SetSwapInterval(0);
        gpuWait(drawn);
        copy(texture, width, height, windowWidth, windowHeight);
        final long copied = flushedFence();
        SDLVideo.SDL_GL_SwapWindow(window);
        makeCurrent(gameWindow, gameContext);
        if (gameInterval != 0) SDLVideo.SDL_GL_SetSwapInterval(gameInterval);
        gpuWait(copied);
    }

    static void copy(int texture, int width, int height, int windowWidth, int windowHeight) {
        attach(texture);
        GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, windowWidth, windowHeight, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_LINEAR);
        attach(0);
        GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT);
    }

    private static void attach(int texture) {
        GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, texture, 0);
    }

    private static long flushedFence() {
        final long fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GL11C.glFlush();
        return fence;
    }

    private static void gpuWait(long fence) {
        GL32C.glWaitSync(fence, 0, GL32C.GL_TIMEOUT_IGNORED);
        GL32C.glDeleteSync(fence);
    }

    @Override
    public boolean setVsync(boolean vsync) {
        return vsync;
    }

    @Override
    public void close() {
        MainThreadExec.runOnMainThread(() -> { SDLVideo.SDL_GL_DestroyContext(context); });
    }
}
