package com.gtnewhorizons.angelica.vulkan.sync;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreTypeCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;

import java.nio.LongBuffer;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;

public final class Timeline implements TimelineView {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final long WAIT_SLICE_NANOS = 1_000_000_000L;
    private static final long WAIT_LOG_NANOS = 10_000_000_000L;

    private static final AtomicLongFieldUpdater<Timeline> COMPLETED = AtomicLongFieldUpdater.newUpdater(Timeline.class, "completed");

    private final VkDevice device;
    private final long semaphore;
    private volatile long allocated;
    private volatile long completed;

    private Timeline(VkDevice device, long semaphore) {
        this.device = device;
        this.semaphore = semaphore;
    }

    public static Timeline create(VkDevice device) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSemaphoreTypeCreateInfo type = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default().semaphoreType(VK12.VK_SEMAPHORE_TYPE_TIMELINE).initialValue(0L);
            final LongBuffer pSemaphore = stack.mallocLong(1);
            Vk.check(VK10.vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(type), null, pSemaphore), "vkCreateSemaphore(timeline)");
            return new Timeline(device, pSemaphore.get(0));
        }
    }

    public long handle() {
        return semaphore;
    }

    public long allocate() {
        return ++allocated;
    }

    public long pendingValue() {
        return allocated + 1;
    }

    public long submitted() {
        return allocated;
    }

    public long knownCompleted() {
        return completed;
    }

    @Override
    public long completed() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer value = stack.mallocLong(1);
            final int result = VK12.vkGetSemaphoreCounterValue(device, semaphore, value);
            if (result != VK10.VK_SUCCESS) Vk.check(result, "vkGetSemaphoreCounterValue");
            return observed(value.get(0));
        }
    }

    @Override
    public boolean isComplete(long value) {
        return value <= completed || value <= completed();
    }

    public void waitFor(long value) {
        if (value <= completed) return;
        final long start = System.nanoTime();
        boolean logged = false;
        while (!await(value, WAIT_SLICE_NANOS)) {
            final long waited = System.nanoTime() - start;
            if (!logged && waited >= WAIT_LOG_NANOS) {
                logged = true;
                LOG.warn("Still waiting for timeline value {} after {} s (completed {}, submitted {})", value, waited / 1_000_000_000L, completed(), allocated);
            }
        }
    }

    public boolean waitFor(long value, long timeoutNanos) {
        if (value <= completed) return true;
        if (timeoutNanos <= 0L) return value <= completed();
        return await(value, timeoutNanos);
    }

    private boolean await(long value, long timeoutNanos) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSemaphoreWaitInfo info = VkSemaphoreWaitInfo.calloc(stack).sType$Default().semaphoreCount(1).pSemaphores(stack.longs(semaphore)).pValues(stack.longs(value));
            final int result = VK12.vkWaitSemaphores(device, info, timeoutNanos);
            if (result == VK10.VK_SUCCESS) {
                observed(value);
                return true;
            }
            if (result != VK10.VK_TIMEOUT) Vk.check(result, "vkWaitSemaphores(" + value + ")");
            return false;
        }
    }

    private long observed(long value) {
        return COMPLETED.accumulateAndGet(this, value, Math::max);
    }

    public void destroy() {
        VK10.vkDestroySemaphore(device, semaphore, null);
    }
}
