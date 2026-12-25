package com.gtnewhorizons.angelica.glsm.suite;

public interface GlBackend {

    void nextFrame();

    int[] window();

    boolean has(Need need);

    /** Names: {@code "BlitSuite.slices[row]"}, or {@code "BlitSuite.slices"} to list all its rows. */
    KnownFailures knownFailures();
}
