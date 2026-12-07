package com.gtnewhorizons.angelica.glsm.loading;

import net.minecraft.launchwrapper.Launch;

public final class Lwjgl3ifyVersion {
    private Lwjgl3ifyVersion() {}

    private static int major() {
        return (Integer) Launch.blackboard.getOrDefault("lwjgl3ify:major-version", Integer.MIN_VALUE);
    }

    public static boolean hasSdlWindow() {
        return major() >= 3;
    }
}
