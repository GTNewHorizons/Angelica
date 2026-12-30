package com.gtnewhorizons.angelica.vulkan.present;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
final class RebuildPolicy {

    enum Reason { NONE, SUBOPTIMAL, REQUIRED }

    static final int FIRST_PATIENCE = 60;
    private static final int MAX_PATIENCE = 1 << 20;

    @Getter(AccessLevel.PACKAGE) private Reason reason = Reason.REQUIRED;
    private int patience;
    private int tolerated;

    void requested() {
        reason = Reason.REQUIRED;
    }

    void presentedSuboptimal() {
        if (reason != Reason.NONE || ++tolerated < patience) return;
        reason = Reason.SUBOPTIMAL;
    }

    void rebuilt(boolean sameExtent) {
        final boolean futile = reason == Reason.SUBOPTIMAL && sameExtent;
        patience = futile ? Math.clamp(patience * 2, FIRST_PATIENCE, MAX_PATIENCE) : 0;
        tolerated = 0;
        reason = Reason.NONE;
    }
}
