package com.gtnewhorizons.angelica.api.shaders;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;

public final class ColorMirror {
    private ColorMirror() {}

    /** Fixed-function draws also write their color to draw buffer 1. The caller binds the framebuffer and draw buffers. */
    public static boolean set(boolean enabled) {
        final boolean previous = GLSMConfig.colorMirror;
        GLSMConfig.colorMirror = enabled;
        return previous;
    }
}
