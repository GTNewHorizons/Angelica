package com.gtnewhorizons.angelica.api.vulkan;

import com.gtnewhorizons.angelica.glsm.backend.NativeAccess;

import java.util.function.LongConsumer;

/** Angelica's Vulkan device. Do not submit to its queue or wait for it. Recorded commands are submitted together with the GL calls around them. */
public final class VulkanAccess {

    private final NativeAccess nativeAccess;

    VulkanAccess(NativeAccess nativeAccess) {
        this.nativeAccess = nativeAccess;
    }

    public long instance() { return nativeAccess.instance(); }
    public long physicalDevice() { return nativeAccess.physicalDevice(); }
    public long device() { return nativeAccess.device(); }
    public int queueFamily() { return nativeAccess.queueFamily(); }

    /**
     * Passes a primary command buffer that is valid during the call. Its commands run in order with the GL calls around it.
     * Needs the GL context. GL calls inside, display lists and glBegin are not allowed.
     */
    public void record(LongConsumer commands) {
        nativeAccess.record(commands);
    }

    /** Runs the task on the render thread once the GPU has finished everything recorded so far. Can be called from any thread. */
    public void whenFinished(Runnable task) {
        nativeAccess.whenFinished(task);
    }

    /** Runs the task on the render thread when the GPU is idle, before the device is destroyed. Destroy your command pools here. */
    public void beforeShutdown(Runnable task) {
        nativeAccess.beforeShutdown(task);
    }
}
