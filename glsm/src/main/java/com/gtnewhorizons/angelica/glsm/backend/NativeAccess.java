package com.gtnewhorizons.angelica.glsm.backend;

import java.util.function.LongConsumer;

public interface NativeAccess {

    long instance();

    long physicalDevice();

    long device();

    int queueFamily();

    void record(LongConsumer commands);

    void whenFinished(Runnable task);

    void beforeShutdown(Runnable task);
}
