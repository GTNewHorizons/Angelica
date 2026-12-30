package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public final class PhysicalDeviceSelector {

    static final int NO_FAMILY = -1;

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final Comparator<Verdict> WORST_FIRST = Comparator.comparing((Verdict v) -> v.candidate().type()).thenComparingLong(v -> v.candidate().largestDeviceLocalHeap());

    private PhysicalDeviceSelector() {}

    public record Options(String deviceOverride, boolean allowCpuDevice, boolean presentable) {}

    public record Verdict(DeviceCandidate candidate, List<String> missing, int graphicsFamily) {

        public boolean accepted() {
            return missing.isEmpty();
        }

        @Override
        public String toString() {
            return candidate.describe() + (accepted() ? ": usable" : ": missing " + missing);
        }
    }

    public static Verdict select(List<DeviceCandidate> candidates, Options options) {
        if (candidates.isEmpty()) throw noDevice("the driver lists none");
        final List<Verdict> verdicts = new ArrayList<>(candidates.size());
        for (DeviceCandidate c : candidates) {
            final Verdict verdict = evaluate(c, options);
            LOG.info("Vulkan physical device {}", verdict);
            verdicts.add(verdict);
        }

        final String override = options.deviceOverride().trim();
        final List<Verdict> pool = override.isEmpty() ? verdicts : matching(verdicts, override);
        if (pool.isEmpty()) throw noDevice("angelica.vulkan.device=" + override + " matches none of " + candidates.stream().map(DeviceCandidate::name).toList());
        return pool.stream().filter(Verdict::accepted).max(WORST_FIRST).orElseThrow(() -> noDevice(pool.stream().map(v -> v.candidate().name() + " lacks " + String.join(", ", v.missing())).collect(Collectors.joining("; "))));
    }

    private static VulkanUnavailableException noDevice(String why) {
        return new VulkanUnavailableException("no usable Vulkan device: " + why);
    }

    static Verdict evaluate(DeviceCandidate c, Options options) {
        if (!ApiVersion.atLeast(c.apiVersion(), VK13.VK_API_VERSION_1_3)) {
            return new Verdict(c, List.of("Vulkan 1.3 (its driver supports " + ApiVersion.format(c.apiVersion()) + ")"), NO_FAMILY);
        }
        final List<String> missing = new ArrayList<>();
        for (DeviceExt ext : DeviceExt.values()) {
            if (ext.use() == DeviceExt.Use.WINDOW_REQUIRED && options.presentable() && !c.extensions().containsKey(ext)) missing.add(ext.vkName());
        }
        for (DeviceFeature feature : DeviceFeature.values()) {
            if (feature.mandatory() && !c.features().contains(feature)) missing.add(feature.vkName());
        }
        requireLimit(missing, "maxColorAttachments", c.limits().maxColorAttachments(), 8);
        requireLimit(missing, "maxImageDimension2D", c.limits().maxImageDimension2D(), 8192);
        final int graphicsFamily = graphicsFamily(c.queueFamilies(), options.presentable());
        if (graphicsFamily == NO_FAMILY) missing.add(options.presentable() ? "graphics and compute queue that can present" : "graphics and compute queue");
        if (c.type() == DeviceCandidate.Type.CPU && !options.allowCpuDevice()) missing.add("angelica.vulkan.allowCpuDevice=true for a CPU device");
        return new Verdict(c, List.copyOf(missing), graphicsFamily);
    }

    static int graphicsFamily(List<QueueFamily> families, boolean presentable) {
        for (QueueFamily f : families) {
            if (!f.has(VK10.VK_QUEUE_GRAPHICS_BIT) || !f.has(VK10.VK_QUEUE_COMPUTE_BIT) || presentable && !f.presentSupported()) continue;
            return f.index();
        }
        return NO_FAMILY;
    }

    private static void requireLimit(List<String> missing, String name, int actual, int minimum) {
        if (actual < minimum) missing.add(name + " " + actual + " < " + minimum);
    }

    private static List<Verdict> matching(List<Verdict> verdicts, String override) {
        final List<Verdict> matches = new ArrayList<>();
        if (override.chars().allMatch(Character::isDigit)) {
            for (Verdict v : verdicts) {
                if (override.equals(Integer.toString(v.candidate().index()))) matches.add(v);
            }
            if (!matches.isEmpty()) return matches;
        }
        final String needle = override.toLowerCase(Locale.ROOT);
        for (Verdict v : verdicts) {
            if (v.candidate().name().toLowerCase(Locale.ROOT).contains(needle)) matches.add(v);
        }
        return matches;
    }
}
