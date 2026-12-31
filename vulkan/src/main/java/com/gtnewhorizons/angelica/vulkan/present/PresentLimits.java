package com.gtnewhorizons.angelica.vulkan.present;

import java.util.concurrent.TimeUnit;

public record PresentLimits(long stallNanos, long exitNanos) {

    public static final PresentLimits GAME = new PresentLimits(TimeUnit.SECONDS.toNanos(1L), TimeUnit.SECONDS.toNanos(10L));
}
