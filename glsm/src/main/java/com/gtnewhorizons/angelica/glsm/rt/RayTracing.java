package com.gtnewhorizons.angelica.glsm.rt;

public final class RayTracing {
    public static final String KEY = "angelica.vkrt";
    private static final boolean REQUESTED = Boolean.getBoolean(KEY);
    public static final String QUEUE_KEY = KEY + ".queue";

    private RayTracing() {}

    public static boolean requested() {
        return REQUESTED;
    }
}
