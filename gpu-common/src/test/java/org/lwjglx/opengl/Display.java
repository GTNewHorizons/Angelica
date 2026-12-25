package org.lwjglx.opengl;

import me.eigenraven.lwjgl3ify.api.DisplayEvents;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public final class Display {

    public static final int PROPERTIES = 5;

    public static final List<String> calls = new ArrayList<>();
    public static RuntimeException createFailure;

    private static long nextWindow;
    private static boolean created;

    private Display() {}

    public static void reset() {
        calls.clear();
        createFailure = null;
        nextWindow = 0L;
        created = false;
        DisplayEvents.reset();
    }

    public static void create(PixelFormat format, ContextAttribs attribs, long sharedWindow) {
        if (created) return;
        DisplayEvents.firePre(PROPERTIES);
        if (createFailure != null) throw createFailure;
        calls.add("window " + ++nextWindow);
        DisplayEvents.firePost(nextWindow);
        created = true;
    }

    public static boolean isCreated() {
        return created;
    }

    public static void destroy() {
        calls.add("destroy window");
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
