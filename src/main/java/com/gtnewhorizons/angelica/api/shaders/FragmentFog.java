package com.gtnewhorizons.angelica.api.shaders;

import com.gtnewhorizons.angelica.glsm.states.FogState;

import java.util.function.IntSupplier;

/** Forces radial distance for fixed-function fog, whatever GL_FOG_DISTANCE_MODE_NV is. */
public final class FragmentFog {
    public static final int OFF = FogState.FRAGMENT_OFF;
    public static final int RADIAL = FogState.FRAGMENT_RADIAL;
    /** Also scales alpha by the fog factor, after the alpha test. */
    public static final int RADIAL_FADE = FogState.FRAGMENT_RADIAL_FADE;

    private FragmentFog() {}

    /** Queried for every fogged draw. */
    public static IntSupplier set(IntSupplier mode) {
        return FogState.setFragmentFog(mode);
    }
}
