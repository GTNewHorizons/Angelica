package org.lwjglx;

import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.sdl.SDLEvents;
import org.lwjglx.opengl.Display;

public final class Lwjgl3ifyEventLoop {

    private Lwjgl3ifyEventLoop() {}

    public static void pumpEvents() {
        Display.calls.add("pump on the window's thread " + MainThreadExec.isMainThread());
        SDLEvents.SDL_PumpEvents();
    }
}
