package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.util.concurrent.TimeUnit;

@Lwjgl3Aware
public final class SdlWindowState {

    private static final long READ_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(16);
    private static final long INVISIBLE_FLAGS = SDLVideo.SDL_WINDOW_HIDDEN | SDLVideo.SDL_WINDOW_MINIMIZED | SDLVideo.SDL_WINDOW_OCCLUDED;

    public volatile int width;
    public volatile int height;
    public volatile int refreshHz;
    public volatile boolean visible;

    private final long window;
    private final Runnable readTask = this::read;
    private long lastReadNanos = System.nanoTime() - READ_INTERVAL_NANOS;

    public SdlWindowState(long window) {
        this.window = window;
        MainThreadExec.runOnMainThread(readTask);
    }

    public void poll() {
        final long now = System.nanoTime();
        if (now - lastReadNanos < READ_INTERVAL_NANOS) return;
        lastReadNanos = now;
        MainStartOnFirstThread.instance().execute(readTask);
    }

    private void read() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer pixelWidth = stack.callocInt(1);
            final IntBuffer pixelHeight = stack.callocInt(1);
            visible = SDLVideo.SDL_GetWindowSizeInPixels(window, pixelWidth, pixelHeight) && (SDLVideo.SDL_GetWindowFlags(window) & INVISIBLE_FLAGS) == 0L;
            width = pixelWidth.get(0);
            height = pixelHeight.get(0);
        }
        final long mode = SDLVideo.nSDL_GetCurrentDisplayMode(SDLVideo.SDL_GetDisplayForWindow(window));
        refreshHz = mode == MemoryUtil.NULL ? 0 : Math.round(SDL_DisplayMode.nrefresh_rate(mode));
    }
}
