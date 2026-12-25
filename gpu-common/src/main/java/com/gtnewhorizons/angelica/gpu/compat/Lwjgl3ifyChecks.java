package com.gtnewhorizons.angelica.gpu.compat;

import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;

public final class Lwjgl3ifyChecks {

    private static final String MIN_VERSION = "3.0.25";

    public static final Check EVENTS = new Check("/me/eigenraven/lwjgl3ify/api/DisplayEvents.class",
        "lwjgl3ify older than " + MIN_VERSION + ", update the mod: https://modrinth.com/mod/lwjgl3ify");
    public static final Check SHADERC = instanceLibrary("/org/lwjgl/util/shaderc/Shaderc.class", "lwjgl-shaderc");
    public static final Check SPVC = instanceLibrary("/org/lwjgl/util/spvc/Spvc.class", "lwjgl-spvc");

    private Lwjgl3ifyChecks() {}

    private static Check instanceLibrary(String resource, String artifact) {
        return new Check(resource, "no " + artifact + " on the classpath; the launcher instance library list predates lwjgl3ify " + MIN_VERSION
            + ", re-apply lwjgl3ify-<version>-multimc.zip (overwrites mmc-pack.json)");
    }
}
