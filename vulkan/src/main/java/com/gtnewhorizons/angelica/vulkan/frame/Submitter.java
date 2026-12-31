package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.GlobalImageState;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.SubmitHistory;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferSubmitInfo;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkSemaphoreSubmitInfo;
import org.lwjgl.vulkan.VkSubmitInfo2;

public final class Submitter {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final Tracy.ZoneId Z_SUBMIT = Tracy.zoneId("vkSubmit", Tracy.COLOR_SWAP);
    private static final long ANSWER_MILLIS = 50L;

    private final Object lock = new Object();
    private final VulkanDevice device;
    private final Timeline timeline;
    private final SubmitHistory history;
    private final GlobalImageState images = new GlobalImageState();
    private final BarrierBatch barriers = new BarrierBatch();
    private final boolean callbacksComeLate;
    private long idlePoint;
    private long lastRecorder;
    private @Nullable Runnable whilePresenting;
    private boolean presenting;
    private boolean closed;
    private boolean failed;
    private @Nullable GpuDeviceLostError lost;

    Submitter(VulkanDevice device, Timeline timeline, SubmitHistory history) {
        this.device = device;
        this.timeline = timeline;
        this.history = history;
        callbacksComeLate = device.caps().device().driverId() == VK12.VK_DRIVER_ID_MOLTENVK;
    }

    long submit(Recorder r, SubmitBatch batch, String label) {
        Tracy.beginCpuZone(Z_SUBMIT);
        try {
            synchronized (lock) {
                awaitPresent();
                requireOpen(r.threadName());
                long point = 0L;
                try {
                    point = submitGraphics(r, batch, label);
                } finally {
                    failed = point == 0L;
                }
                return point;
            }
        } finally {
            Tracy.endZone();
        }
    }

    private void requireOpen(String thread) {
        if (closed) throw new IllegalStateException("Vulkan is shut down, but thread '" + thread + "' still submits");
        if (lost != null) throw lostBefore(thread);
        if (failed) throw new IllegalStateException("Thread '" + thread + "' cannot submit: an earlier submit failed");
    }

    private GpuDeviceLostError lostBefore(String thread) {
        final GpuDeviceLostError again = new GpuDeviceLostError("a submit of thread '" + thread + "'", "it was lost before");
        again.initCause(lost);
        return again;
    }

    private long submitGraphics(Recorder r, SubmitBatch batch, String label) {
        final int count = batch.count();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkCommandBufferSubmitInfo.Buffer commands = VkCommandBufferSubmitInfo.calloc(count * 2, stack);
            if (lastRecorder != 0L && lastRecorder != r.id()) {
                barriers.addMemory(VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK13.VK_ACCESS_2_MEMORY_WRITE_BIT, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT);
            }
            lastRecorder = r.id();
            int n = 0;
            for (int i = 0; i < count; i++) {
                images.reconcile(batch.layouts(i), barriers);
                n = addBarriers(r.commands().pools(), commands, n);
                commands.get(n++).sType$Default().commandBuffer(batch.commands(i));
            }
            r.counters().add(RecorderCounters.SUBMITS, 1);
            return submit(stack, commands.limit(n), VkSemaphoreSubmitInfo.calloc(1, stack), r.threadName(), label);
        }
    }

    private int addBarriers(CommandPools pools, VkCommandBufferSubmitInfo.Buffer commands, int n) {
        if (barriers.isEmpty()) return n;
        final VkCommandBuffer cmd = pools.begin();
        barriers.flush(cmd);
        Vk.check(VK10.vkEndCommandBuffer(cmd), "vkEndCommandBuffer(submit prologue)");
        commands.get(n).sType$Default().commandBuffer(cmd);
        return n + 1;
    }

    private static void signal(VkSemaphoreSubmitInfo.Buffer signals, int i, long handle, long value) {
        signals.get(i).sType$Default().semaphore(handle).value(value).stageMask(VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
    }

    private long submit(MemoryStack stack, VkCommandBufferSubmitInfo.Buffer commands, VkSemaphoreSubmitInfo.Buffer signals, String thread, String label) {
        requireOpen(thread);
        final long value = timeline.pendingValue();
        signal(signals, 0, timeline.handle(), value);
        final VkSubmitInfo2.Buffer submit = VkSubmitInfo2.calloc(1, stack);
        submit.get(0).sType$Default().pCommandBufferInfos(commands).pSignalSemaphoreInfos(signals);
        history.record(value, thread, commands.remaining(), label);
        final int result = VK13.vkQueueSubmit2(device.graphicsQueue(), submit, VK10.VK_NULL_HANDLE);
        if (result != VK10.VK_SUCCESS) {
            try {
                Vk.check(result, "vkQueueSubmit2(" + label + ")");
            } catch (GpuDeviceLostError e) {
                lost = e;
                throw e;
            }
        }
        return timeline.allocate();
    }

    public long submitPresentCopy(VkCommandBuffer cmd, TrackedImage source, ImageUse read, CommandPools pools, long blitSemaphore) {
        synchronized (lock) {
            awaitPresent();
            long point = 0L;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final VkCommandBufferSubmitInfo.Buffer commands = VkCommandBufferSubmitInfo.calloc(2, stack);
                images.use(source, read, barriers);
                final int n = addBarriers(pools, commands, 0);
                commands.get(n).sType$Default().commandBuffer(cmd);
                commands.limit(n + 1);
                final VkSemaphoreSubmitInfo.Buffer signals = VkSemaphoreSubmitInfo.calloc(2, stack);
                if (blitSemaphore != 0L) signal(signals, 1, blitSemaphore, 0L);
                else signals.limit(1);
                point = submit(stack, commands, signals, Thread.currentThread().getName(), "present copy");
            } finally {
                failed = point == 0L;
            }
            return point;
        }
    }

    public void whilePresenting(Runnable answerMessages) {
        synchronized (lock) {
            whilePresenting = answerMessages;
        }
    }

    public int present(VkPresentInfoKHR info) {
        synchronized (lock) {
            if (whilePresenting == null) return queuePresent(info);
            awaitPresent();
            presenting = true;
        }
        try {
            return queuePresent(info);
        } finally {
            synchronized (lock) {
                presenting = false;
                lock.notifyAll();
            }
        }
    }

    private int queuePresent(VkPresentInfoKHR info) {
        return KHRSwapchain.vkQueuePresentKHR(device.graphicsQueue(), info);
    }

    private void awaitPresent() {
        if (!presenting) return;
        final long start = System.nanoTime();
        boolean answered = false;
        boolean interrupted = false;
        while (presenting) {
            try {
                lock.wait(ANSWER_MILLIS);
            } catch (InterruptedException _) {
                interrupted = true;
            }
            if (!presenting) break;
            whilePresenting.run();
            answered = true;
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (answered) LOG.debug("Thread '{}' waited {} ms for a present while the window answered messages", Thread.currentThread().getName(), (System.nanoTime() - start) / 1_000_000L);
    }

    public void waitQueueIdle() {
        synchronized (lock) {
            awaitPresent();
            Vk.check(VK10.vkQueueWaitIdle(device.graphicsQueue()), "vkQueueWaitIdle");
            idlePoint = timeline.submitted();
        }
    }

    // MoltenVK still uses command pools and swapchains after their fence is signaled
    public void awaitCallbacks(long lastUse) {
        synchronized (lock) {
            if (!callbacksComeLate || lastUse <= idlePoint) return;
            try {
                waitQueueIdle();
            } catch (RuntimeException | GpuDeviceLostError e) {
                LOG.error("Destroying Vulkan objects without an idle queue", e);
            }
        }
    }

    void closeAndWaitDeviceIdle() {
        synchronized (lock) {
            awaitPresent();
            closed = true;
            Vk.check(VK10.vkDeviceWaitIdle(device.handle()), "vkDeviceWaitIdle");
        }
    }

    void forget(TrackedImage image) {
        synchronized (lock) {
            images.forget(image);
        }
    }
}
