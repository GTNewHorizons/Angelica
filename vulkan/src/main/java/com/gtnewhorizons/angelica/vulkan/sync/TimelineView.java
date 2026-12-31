package com.gtnewhorizons.angelica.vulkan.sync;

public interface TimelineView {

    long completed();

    default boolean isComplete(long value) {
        return value <= completed();
    }
}
