package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryHeap;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryType;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.fail;

final class Candidates {

    static final int GRAPHICS_COMPUTE_TRANSFER = VK10.VK_QUEUE_GRAPHICS_BIT | VK10.VK_QUEUE_COMPUTE_BIT | VK10.VK_QUEUE_TRANSFER_BIT;

    private Candidates() {}

    static Builder usable(int index, String name) {
        return new Builder(index, name).with(DeviceExt.SWAPCHAIN);
    }

    static Builder complete() {
        final Builder b = usable(0, "complete");
        for (DeviceExt ext : DeviceExt.values()) {
            if (ext != DeviceExt.PORTABILITY_SUBSET) b.with(ext);
        }
        for (DeviceFeature feature : DeviceFeature.values()) {
            b.with(feature);
        }
        return b;
    }

    static final class Builder {
        private final int index;
        private final String name;
        private DeviceCandidate.Type type = DeviceCandidate.Type.DISCRETE;
        private int apiVersion = VK13.VK_API_VERSION_1_3;
        private final Map<DeviceExt, String> extensions = new EnumMap<>(DeviceExt.class);
        private final Set<DeviceFeature> features = EnumSet.noneOf(DeviceFeature.class);
        private int driver = VK12.VK_DRIVER_ID_NVIDIA_PROPRIETARY;
        private int maxColorAttachments = 8;
        private boolean fastLinking = true;
        private boolean independentInterpolation = true;
        private boolean provokingModePerPipeline = true;
        private List<QueueFamily> families = List.of(new QueueFamily(0, GRAPHICS_COMPUTE_TRANSFER, 64, true));
        private final List<MemoryHeap> heaps = new ArrayList<>();
        private final List<MemoryType> types = new ArrayList<>();

        private Builder(int index, String name) {
            this.index = index;
            this.name = name;
            for (DeviceFeature f : DeviceFeature.values()) {
                if (f.tier() != DeviceFeature.Tier.OPTIONAL) features.add(f);
            }
            memory(8L << 30, VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        }

        Builder type(DeviceCandidate.Type type) {
            this.type = type;
            return this;
        }

        Builder api(int version) {
            apiVersion = version;
            return this;
        }

        Builder driver(int id) {
            driver = id;
            return this;
        }

        Builder with(DeviceExt ext) {
            return with(ext, ext.vkName());
        }

        Builder with(DeviceExt ext, String name) {
            extensions.put(ext, name);
            return this;
        }

        Builder with(DeviceFeature... f) {
            features.addAll(List.of(f));
            return this;
        }

        Builder without(DeviceExt ext) {
            extensions.remove(ext);
            return this;
        }

        Builder without(DeviceFeature f) {
            features.remove(f);
            return this;
        }

        Builder colorAttachments(int n) {
            maxColorAttachments = n;
            return this;
        }

        Builder fastLinking(boolean on) {
            fastLinking = on;
            return this;
        }

        Builder independentInterpolation(boolean on) {
            independentInterpolation = on;
            return this;
        }

        Builder provokingModePerPipeline(boolean on) {
            provokingModePerPipeline = on;
            return this;
        }

        Builder families(QueueFamily... f) {
            families = List.of(f);
            return this;
        }

        Builder onlyMemory(long heapBytes, int typeFlags) {
            heaps.clear();
            types.clear();
            return memory(heapBytes, typeFlags);
        }

        Builder memory(long heapBytes, int typeFlags) {
            heaps.add(new MemoryHeap(heapBytes, VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT));
            types.add(new MemoryType(typeFlags, heaps.size() - 1));
            return this;
        }

        DeviceCandidate build() {
            final DeviceCandidate.Limits limits = new DeviceCandidate.Limits(
                16384, 16384, 2048, 16384, 2048, 65536, 1L << 31, 16, 15, 16, 1024, 16, 4096, 15, 2047, 2048, 1, maxColorAttachments, 1024,
                Integer.MAX_VALUE, 32768, 32768, 64, 16, 16.0f, 15.0f, 4000, 1.0f, 64.0f, 1.0f, 2048.0f, 1.0f,
                IntArrayList.wrap(new int[] {65535, 65535, 65535}), IntArrayList.wrap(new int[] {1024, 1024, 64}), 49152, fastLinking, independentInterpolation, provokingModePerPipeline,
                96, 90, 96, 1024, 96, 64, 64, 64, 64, 1, 128, 8, 1 << 27, 16, 1L << 40, 1024);
            return new DeviceCandidate(index, name, type, apiVersion, 0x10de, 0x1234, driver, "NVIDIA", "1.0", extensions, features, limits, families, heaps, types);
        }

        VkCaps caps(String disabled) {
            return VkCaps.build(build(), 0, DisabledPaths.parse(disabled, message -> fail(message)), true, true);
        }
    }
}
