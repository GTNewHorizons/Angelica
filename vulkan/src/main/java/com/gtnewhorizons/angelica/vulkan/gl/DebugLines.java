package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.device.ApiVersion;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate;
import com.gtnewhorizons.angelica.vulkan.device.DeviceExt;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

final class DebugLines {

    private static final long SHOWN_NANOS = 500_000_000L;
    private static final long LONGEST_GAP_NANOS = 4L * SHOWN_NANOS;

    private final VulkanSession session;
    private final long[] counts = new long[RecorderCounters.COUNT];
    private long countedFrame;
    private @Nullable String perFrame;
    private long shownNanos;
    private long shownFrames;
    private @Nullable String shown;

    DebugLines(VulkanSession session) {
        this.session = session;
    }

    void append(List<String> lines) {
        final DeviceCandidate device = session.caps.device();
        lines.add("Device: " + device.name() + ", Vulkan " + ApiVersion.format(device.apiVersion()));
        lines.add(("Driver: " + device.driverName() + " " + device.driverInfo()).trim());
        final Allocations memory = session.allocations;
        final Allocations.Budget budget = memory.deviceLocalBudget();
        lines.add("GPU memory: " + mib(budget.used()) + " of " + mib(budget.allowed()) + " MiB" + (session.caps.enabled(DeviceExt.MEMORY_BUDGET) ? "" : " (estimated)"));
        lines.add("GPU buffers: " + mib(memory.bytes(MemoryClass.DEVICE)) + " MiB");
        lines.add("CPU buffers: " + mib(memory.bytes(MemoryClass.HOST)) + " MiB (" + mib(memory.hostDeviceLocalBytes()) + " MiB in GPU memory), uploads "
            + mib(memory.bytes(MemoryClass.STAGING) + memory.bytes(MemoryClass.UNIFORMS)) + " MiB, downloads " + mib(memory.bytes(MemoryClass.READBACK)) + " MiB");
        count();
        if (perFrame != null) lines.add(perFrame);
        countShown();
        if (shown != null) lines.add(shown);
        lines.add("Pipelines " + session.pipelines.drawCounts());
        if (session.instance.validationActive()) lines.add("Validation errors: " + session.instance.errors());
    }

    private void count() {
        final long frame = session.recorder().recorder.frameNumber();
        final double frames = frame - countedFrame;
        if (frames <= 0.0) return;
        countedFrame = frame;
        session.recorders.takeCounters(counts);
        perFrame = String.format(Locale.ROOT, "Per frame: %.1f render passes, %.1f submits, %.1f uploads (%.1f KiB)", counts[RecorderCounters.RENDER_PASSES] / frames,
            counts[RecorderCounters.SUBMITS] / frames, counts[RecorderCounters.UPLOADS] / frames, counts[RecorderCounters.UPLOAD_BYTES] / frames / 1024.0);
    }

    private void countShown() {
        final SwapchainPresenter presenter = session.frames.presenter();
        if (presenter == null) return;
        final long now = System.nanoTime();
        final long passed = now - shownNanos;
        if (passed < SHOWN_NANOS) return;
        final long frames = presenter.shownFrames();
        if (passed < LONGEST_GAP_NANOS) {
            shown = "Frames sent to the screen: " + Math.round((frames - shownFrames) * 1e9 / passed) + " per second" + (presenter.isOnLayer() ? ", Metal presenter" : "");
        }
        shownNanos = now;
        shownFrames = frames;
    }

    private static long mib(long bytes) {
        return bytes >> 20;
    }
}
