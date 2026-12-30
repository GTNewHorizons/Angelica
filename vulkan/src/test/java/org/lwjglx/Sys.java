package org.lwjglx;

import org.lwjgl.sdl.SDLError;

public final class Sys {

    private Sys() {}

    public static void initialize() {
        // Legitimate no-op: the tests start SDL themselves
    }

    public static void checkSdl(boolean result) {
        if (!result) throw new IllegalStateException(SDLError.SDL_GetError());
    }
}
