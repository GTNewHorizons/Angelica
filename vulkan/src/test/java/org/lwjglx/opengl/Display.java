package org.lwjglx.opengl;

import me.eigenraven.lwjgl3ify.api.DisplayEvents;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

public final class Display {

    public static final int WIDTH = 320;
    public static final int HEIGHT = 240;

    public enum Trouble {
        NONE,
        NO_VULKAN_FLAG,
        BEFORE_THE_WINDOW,
        AFTER_THE_LISTENERS
    }

    public static final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    public static Trouble nextTrouble = Trouble.NONE;

    protected static DrawableGL drawable;

    private static volatile long window;
    private static volatile boolean created;
    private static int width = 1;
    private static int height = 1;

    private Display() {}

    public static void reset() {
        calls.clear();
        nextTrouble = Trouble.NONE;
        drawable = null;
        width = 1;
        height = 1;
        DisplayEvents.reset();
    }

    public static void create(PixelFormat format, ContextAttribs attribs, long sharedWindow) {
        if (created) return;
        MainThreadExec.runOnMainThread(Display::createOnWindowsThread);
    }

    private static void createOnWindowsThread() {
        final Trouble trouble = nextTrouble;
        nextTrouble = Trouble.NONE;
        final int props = SDLProperties.SDL_CreateProperties();
        try {
            SDLProperties.SDL_SetNumberProperty(props, SDLVideo.SDL_PROP_WINDOW_CREATE_WIDTH_NUMBER, WIDTH);
            SDLProperties.SDL_SetNumberProperty(props, SDLVideo.SDL_PROP_WINDOW_CREATE_HEIGHT_NUMBER, HEIGHT);
            DisplayEvents.firePre(props);
            if (trouble == Trouble.NO_VULKAN_FLAG) SDLProperties.SDL_ClearProperty(props, SDLVideo.SDL_PROP_WINDOW_CREATE_VULKAN_BOOLEAN);
            if (trouble == Trouble.BEFORE_THE_WINDOW) throw new RuntimeException("Could not create the Display window");
            final boolean vulkan = SDLProperties.SDL_GetBooleanProperty(props, SDLVideo.SDL_PROP_WINDOW_CREATE_VULKAN_BOOLEAN, false);
            window = SDLVideo.SDL_CreateWindowWithProperties(props);
            if (window == 0L) throw new AssertionError(SDLError.SDL_GetError());
            calls.add(vulkan ? "Vulkan window" : "window");
            DisplayEvents.firePost(window);
        } finally {
            SDLProperties.SDL_DestroyProperties(props);
        }
        if (trouble == Trouble.AFTER_THE_LISTENERS) throw new RuntimeException("Could not create the Mouse");
        width = WIDTH;
        height = HEIGHT;
        created = true;
    }

    public static boolean isCreated() {
        return created;
    }

    public static long getWindow() {
        return window;
    }

    public static Drawable getDrawable() {
        return drawable;
    }

    public static synchronized int getWidth() {
        return width;
    }

    public static synchronized int getHeight() {
        return height;
    }

    public static void destroy() {
        MainThreadExec.runOnMainThread(() -> SDLVideo.SDL_DestroyWindow(window));
        calls.add("destroy window");
        window = 0L;
        created = false;
    }

    public static boolean isCloseRequested() {
        calls.add("clear close request");
        return false;
    }

    public static int setIcon(ByteBuffer[] icons) {
        calls.add("icons " + icons.length);
        return icons.length;
    }
}
