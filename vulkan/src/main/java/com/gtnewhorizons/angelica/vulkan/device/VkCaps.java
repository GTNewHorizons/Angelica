package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryHeap;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryType;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Accessors(fluent = true)
public final class VkCaps {

    @Getter private final DeviceCandidate device;
    @Getter private final int graphicsFamily;
    private final Map<DeviceExt, String> extensions;
    private final EnumSet<DeviceFeature> features;
    @Getter private final boolean rebar;
    @Getter private final int timestampValidBits;
    @Getter private final float lineWidthMin;
    @Getter private final float lineWidthMax;
    @Getter private final float pointSizeMin;
    @Getter private final float pointSizeMax;
    @Getter private final int maxDrawIndirectCount;
    @Getter private final int maxMultiDraws;
    @Getter @Setter(AccessLevel.PACKAGE) private List<DeviceRequest> granted = List.of();

    private VkCaps(DeviceCandidate device, int graphicsFamily, Map<DeviceExt, String> extensions, EnumSet<DeviceFeature> features, boolean rebar) {
        this.device = device;
        this.graphicsFamily = graphicsFamily;
        this.extensions = extensions;
        this.features = features;
        this.rebar = rebar;
        this.timestampValidBits = timestampValidBits(device, graphicsFamily);
        final boolean wideLines = features.contains(DeviceFeature.WIDE_LINES);
        this.lineWidthMin = wideLines ? device.limits().lineWidthMin() : 1.0f;
        this.lineWidthMax = wideLines ? device.limits().lineWidthMax() : 1.0f;
        final boolean largePoints = features.contains(DeviceFeature.LARGE_POINTS);
        this.pointSizeMin = largePoints ? device.limits().pointSizeMin() : 1.0f;
        this.pointSizeMax = largePoints ? device.limits().pointSizeMax() : 1.0f;
        this.maxDrawIndirectCount = features.contains(DeviceFeature.MULTI_DRAW_INDIRECT) ? device.limits().maxDrawIndirectCount() : 1;
        this.maxMultiDraws = features.contains(DeviceFeature.MULTI_DRAW) ? device.limits().maxMultiDrawCount() : 0;
    }

    public static VkCaps build(DeviceCandidate device, int graphicsFamily, DisabledPaths disabled, boolean presentable, boolean instanceHasSurfaceMaintenance1) {
        final Map<DeviceExt, String> extensions = new EnumMap<>(DeviceExt.class);
        device.extensions().forEach((ext, name) -> {
            if (isWanted(ext, disabled, presentable, instanceHasSurfaceMaintenance1)) extensions.put(ext, name);
        });

        final EnumSet<DeviceFeature> features = EnumSet.noneOf(DeviceFeature.class);
        for (DeviceFeature feature : DeviceFeature.values()) {
            if (isUsable(feature, device, disabled, extensions) && features.containsAll(feature.requires())) features.add(feature);
        }
        if (!features.contains(DeviceFeature.PRESENT_WAIT)) features.remove(DeviceFeature.PRESENT_ID);

        for (DeviceFeature feature : DeviceFeature.values()) {
            final DeviceExt ext = feature.extension();
            if (feature.tier() == DeviceFeature.Tier.OPTIONAL && ext != null && !anyFeatureOf(ext, features)) extensions.remove(ext);
        }
        if (!features.contains(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY)) extensions.remove(DeviceExt.PIPELINE_LIBRARY);

        final boolean rebar = !disabled.allOptional() && !disabled.rebar() && hasRebar(device);
        return new VkCaps(device, graphicsFamily, extensions, features, rebar);
    }

    private static boolean isWanted(DeviceExt ext, DisabledPaths disabled, boolean presentable, boolean instanceHasSurfaceMaintenance1) {
        return switch (ext.use()) {
            case ENABLE_IF_LISTED -> true;
            case WINDOW_REQUIRED -> presentable;
            case WINDOW_OPTIONAL -> presentable && !disabled.disables(ext) && (instanceHasSurfaceMaintenance1 || ext != DeviceExt.SWAPCHAIN_MAINTENANCE_1);
            case OPTIONAL -> !disabled.disables(ext);
        };
    }

    private static boolean isUsable(DeviceFeature feature, DeviceCandidate device, DisabledPaths disabled, Map<DeviceExt, String> extensions) {
        if (!device.features().contains(feature) || disabled.disables(feature)) return false;
        // KosmicKrisp ends the render pass on each such draw with flat inputs
        if (feature == DeviceFeature.PROVOKING_VERTEX_LAST && (isKosmicKrisp(device) || !device.limits().provokingVertexModePerPipeline())) return false;
        // MoltenVK draws a dynamic fan as a triangle list
        if (feature == DeviceFeature.TRIANGLE_FANS && device.driverId() == VK12.VK_DRIVER_ID_MOLTENVK) return false;
        if (feature.tier() != DeviceFeature.Tier.OPTIONAL || feature.extension() == null) return true;
        if (!extensions.containsKey(feature.extension())) return false;
        return feature != DeviceFeature.GRAPHICS_PIPELINE_LIBRARY || extensions.containsKey(DeviceExt.PIPELINE_LIBRARY) && device.limits().graphicsPipelineLibraryFastLinking() && device.limits().graphicsPipelineLibraryIndependentInterpolation();
    }

    private static boolean isKosmicKrisp(DeviceCandidate device) {
        return device.driverId() == VK12.VK_DRIVER_ID_MESA_KOSMICKRISP;
    }

    private static boolean anyFeatureOf(DeviceExt ext, Set<DeviceFeature> features) {
        for (DeviceFeature feature : features) {
            if (feature.tier() == DeviceFeature.Tier.OPTIONAL && feature.extension() == ext) return true;
        }
        return false;
    }

    private static boolean hasRebar(DeviceCandidate device) {
        final long visible = largestHeap(device, VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        return visible > largestHeap(device, VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) / 10L * 9L;
    }

    private static long largestHeap(DeviceCandidate device, int properties) {
        long largest = 0L;
        for (MemoryType type : device.memoryTypes()) {
            if ((type.propertyFlags() & properties) == properties) largest = Math.max(largest, device.heaps().get(type.heapIndex()).size());
        }
        return largest;
    }

    private static int timestampValidBits(DeviceCandidate device, int family) {
        for (QueueFamily f : device.queueFamilies()) {
            if (f.index() == family) return f.timestampValidBits();
        }
        throw new IllegalArgumentException("Queue family " + family + " does not exist on " + device.name());
    }

    public boolean has(DeviceFeature feature) {
        return features.contains(feature);
    }

    public boolean enabled(DeviceExt extension) {
        return extensions.containsKey(extension);
    }

    public List<String> enabledExtensionNames() {
        final Set<String> names = new LinkedHashSet<>(extensions.values());
        for (DeviceRequest request : granted) {
            names.addAll(request.extensions);
        }
        return List.copyOf(names);
    }

    public FeatureChain enabledFeatures(MemoryStack stack) {
        final FeatureChain chain = new FeatureChain(stack, extensions.keySet());
        for (DeviceFeature feature : features) {
            feature.enable(chain);
        }
        for (DeviceRequest request : granted) {
            chain.add(request, stack);
            chain.enable(request);
        }
        return chain;
    }

    FeatureChain queryFor(DeviceRequest request, MemoryStack stack) {
        final FeatureChain chain = new FeatureChain(stack, extensions.keySet());
        chain.add(request, stack);
        return chain;
    }

    public boolean grantsShaderCapability(int capability) {
        return granted.stream().anyMatch(request -> request.shaderCapabilities.contains(capability));
    }

    public DeviceCandidate.Limits limits() {
        return device.limits();
    }

    public int maxClipDistances() {
        return has(DeviceFeature.SHADER_CLIP_DISTANCE) ? device.limits().maxClipDistances() : 0;
    }

    public void logSummary(Logger log) {
        log.info("Vulkan: {}", device.describe());
        log.info("Vulkan extensions: {}", String.join(" ", extensions.values()));
        log.info("Vulkan features off: {}", featureNames(EnumSet.complementOf(features)));
        log.info("Vulkan ReBAR: {}", rebar);
        log.info("Vulkan graphics queue: family {}, timestamps {} bits", graphicsFamily, timestampValidBits);
        if (!log.isDebugEnabled()) return;
        log.debug("Vulkan features: {}", featureNames(features));
        log.debug("Vulkan limits: {}", device.limits());
        for (MemoryHeap heap : device.heaps()) {
            log.debug("Vulkan heap: {} MiB, flags 0x{}", heap.size() >> 20, Integer.toHexString(heap.flags()));
        }
    }

    private static String featureNames(Set<DeviceFeature> features) {
        final List<String> names = new ArrayList<>(features.size());
        for (DeviceFeature feature : features) {
            names.add(feature.vkName());
        }
        return String.join(" ", names);
    }
}
