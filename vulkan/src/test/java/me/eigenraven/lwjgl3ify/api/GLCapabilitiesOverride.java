package me.eigenraven.lwjgl3ify.api;

import org.lwjglx.opengl.Display;

import java.util.Set;

public final class GLCapabilitiesOverride {

    private GLCapabilitiesOverride() {}

    public static void set(Set<String> names) {
        Display.calls.add(names.isEmpty() ? "no capability names" : "capability names");
    }
}
