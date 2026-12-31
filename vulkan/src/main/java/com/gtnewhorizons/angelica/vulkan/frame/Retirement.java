package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;

final class Retirement implements RecordingEpochs.Parked {

    private final DeferredDestroyQueue queue;
    private final Destroyable destroyable;
    private long point;
    private int holds = 1;

    Retirement(DeferredDestroyQueue queue, Destroyable destroyable) {
        this.queue = queue;
        this.destroyable = destroyable;
    }

    synchronized void hold() {
        holds++;
    }

    synchronized boolean tryHold() {
        if (holds == 0) return false;
        holds++;
        return true;
    }

    @Override
    public void submitted(long submit) {
        final long last;
        synchronized (this) {
            point = Math.max(point, submit);
            if (--holds > 0) return;
            last = point;
        }
        queue.retire(last, destroyable);
    }
}
