package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.glsm.backend.NativeAccess;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongConsumer;

public final class VulkanNativeAccess implements NativeAccess {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final Tracy.ZoneId Z_COMMANDS = Tracy.zoneId("vkModCommands");
    private static final Tracy.ZoneId Z_TASKS = Tracy.zoneId("vkModTasks");

    private final VulkanSession session;
    private final DeferredDestroyQueue finished = new DeferredDestroyQueue();
    private final List<Runnable> atShutdown = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    VulkanNativeAccess(VulkanSession session) {
        this.session = session;
    }

    void grant() {
        for (DeviceRequest request : session.caps.granted()) {
            request.access = this;
        }
    }

    @Override public long instance() { return session.instance.handle().address(); }
    @Override public long physicalDevice() { return session.device.handle().getPhysicalDevice().address(); }
    @Override public long device() { return session.device.handle().address(); }
    @Override public int queueFamily() { return session.caps.graphicsFamily(); }

    @Override
    public void record(LongConsumer commands) {
        GLStateManager.requireContext("record()");
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isInsideBegin()) throw new IllegalStateException("record() inside of a display list or between glBegin and glEnd");
        GLStateManager.beforeUncapturedStateChange();
        Tracy.beginZone(Z_COMMANDS);
        try {
            final Recorder recorder = session.operation().recorder;
            recorder.worked(1);
            recorder.commands().foreign(commands);
        } finally {
            Tracy.endZone();
        }
    }

    @Override
    public void whenFinished(Runnable task) {
        if (takesTasks()) session.recorders.retireAfterOpenRecordings(finished, () -> run(task));
    }

    @Override
    public void beforeShutdown(Runnable task) {
        if (takesTasks()) atShutdown.add(task);
    }

    private boolean takesTasks() {
        if (closed) LOG.error("A mod's task came after the end of Vulkan and does not run", new IllegalStateException());
        return !closed;
    }

    void runFinished() {
        if (session.caps.granted().isEmpty() || !GLStateManager.isMainThread()) return;
        Tracy.beginCpuZone(Z_TASKS);
        try {
            finished.drain(session.recorders.timeline());
        } finally {
            Tracy.endZone();
        }
    }

    void shutdown() {
        finished.drain(() -> Long.MAX_VALUE);
        closed = true;
        atShutdown.forEach(VulkanNativeAccess::run);
        for (DeviceRequest request : session.caps.granted()) {
            request.access = null;
            request.problem = "Vulkan has shut down";
        }
    }

    private static void run(Runnable task) {
        try {
            task.run();
        } catch (Throwable t) {
            LOG.error("A mod's task for the Vulkan device failed", t);
        }
    }
}
