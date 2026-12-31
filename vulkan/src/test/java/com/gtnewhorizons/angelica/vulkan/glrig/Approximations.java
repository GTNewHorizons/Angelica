package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;

public final class Approximations {

    private Approximations() {}

    public static void forget(Approximation result) {
        synchronized (Approximation.class) {
            Reflect.setStatic(Approximation.class, "reported", Reflect.<Long>getStatic(Approximation.class, "reported") & ~(1L << result.ordinal()));
        }
    }

    public static boolean reported(Approximation result) {
        return (Reflect.<Long>getStatic(Approximation.class, "reported") & 1L << result.ordinal()) != 0L;
    }
}
