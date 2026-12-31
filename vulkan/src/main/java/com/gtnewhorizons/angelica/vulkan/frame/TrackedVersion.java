package com.gtnewhorizons.angelica.vulkan.frame;

import java.util.concurrent.atomic.AtomicLong;

public abstract class TrackedVersion {

    private static final AtomicLong SERIALS = new AtomicLong();

    public final long serial = SERIALS.incrementAndGet();

    volatile Use uses;
    long lastUse;
    long lastWrite;
    int pins;
    boolean retired;
    Retirement retirement;
}
