package org.lwjglx.input;

import org.lwjglx.opengl.Display;

public final class Mouse {

    private Mouse() {}

    public static void setGrabbed(boolean grab) {
        Display.calls.add("grabbed " + grab);
    }
}
