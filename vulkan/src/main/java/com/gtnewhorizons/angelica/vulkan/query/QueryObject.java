package com.gtnewhorizons.angelica.vulkan.query;

import org.jetbrains.annotations.Nullable;

final class QueryObject {

    enum Kind {
        SAMPLES_PASSED,
        ANY_SAMPLES_PASSED,
        TIMESTAMP,
        TIME_ELAPSED
    }

    enum Status {
        OK,
        PENDING,
        NO_RESULT
    }

    @Nullable Kind kind;
    int head = -1;
    int tail = -1;
    int folded;
    boolean active;
    boolean ended;
    boolean lost;
    boolean polled;
    int users;
    long missingSince;
    long value;
}
