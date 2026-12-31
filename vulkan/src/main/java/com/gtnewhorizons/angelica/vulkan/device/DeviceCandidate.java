package com.gtnewhorizons.angelica.vulkan.device;

import it.unimi.dsi.fastutil.ints.IntList;
import org.lwjgl.vulkan.VK10;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public record DeviceCandidate(
    int index,
    String name,
    Type type,
    int apiVersion,
    int vendorId,
    int deviceId,
    int driverId,
    String driverName,
    String driverInfo,
    Map<DeviceExt, String> extensions,
    Set<DeviceFeature> features,
    Limits limits,
    List<QueueFamily> queueFamilies,
    List<MemoryHeap> heaps,
    List<MemoryType> memoryTypes) {

    public enum Type {
        OTHER, CPU, VIRTUAL, INTEGRATED, DISCRETE;

        public static Type of(int vkPhysicalDeviceType) {
            return switch (vkPhysicalDeviceType) {
                case VK10.VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> DISCRETE;
                case VK10.VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> INTEGRATED;
                case VK10.VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> VIRTUAL;
                case VK10.VK_PHYSICAL_DEVICE_TYPE_CPU -> CPU;
                default -> OTHER;
            };
        }
    }

    public record Limits(
        int maxImageDimension1D,
        int maxImageDimension2D,
        int maxImageDimension3D,
        int maxImageDimensionCube,
        int maxImageArrayLayers,
        int maxUniformBufferRange,
        long maxStorageBufferRange,
        int maxPerStageDescriptorSamplers,
        int maxPerStageDescriptorUniformBuffers,
        int maxPerStageDescriptorStorageBuffers,
        int maxPerStageDescriptorSampledImages,
        int maxPerStageDescriptorStorageImages,
        int maxPerStageResources,
        int maxDescriptorSetUniformBuffersDynamic,
        int maxVertexInputAttributeOffset,
        int maxVertexInputBindingStride,
        int minVertexInputBindingStrideAlignment,
        int maxColorAttachments,
        int maxComputeWorkGroupInvocations,
        int maxDrawIndirectCount,
        int maxViewportWidth,
        int maxViewportHeight,
        int minUniformBufferOffsetAlignment,
        int minStorageBufferOffsetAlignment,
        float maxSamplerAnisotropy,
        float maxSamplerLodBias,
        int maxSamplerAllocationCount,
        float lineWidthMin,
        float lineWidthMax,
        float pointSizeMin,
        float pointSizeMax,
        float timestampPeriod,
        IntList maxComputeWorkGroupCount,
        IntList maxComputeWorkGroupSize,
        int maxComputeSharedMemorySize,
        boolean graphicsPipelineLibraryFastLinking,
        boolean graphicsPipelineLibraryIndependentInterpolation,
        boolean provokingVertexModePerPipeline,
        int maxDescriptorSetSamplers,
        int maxDescriptorSetUniformBuffers,
        int maxDescriptorSetStorageBuffers,
        int maxDescriptorSetSampledImages,
        int maxDescriptorSetStorageImages,
        int maxVertexOutputComponents,
        int maxGeometryInputComponents,
        int maxGeometryOutputComponents,
        int maxFragmentInputComponents,
        int maxFragmentDualSrcAttachments,
        int maxFragmentCombinedOutputResources,
        int maxClipDistances,
        int maxTexelBufferElements,
        int minTexelBufferOffsetAlignment,
        long maxBufferSize,
        int maxMultiDrawCount) {}

    public record QueueFamily(int index, int flags, int timestampValidBits, boolean presentSupported) {

        public boolean has(int queueFlagBit) {
            return (flags & queueFlagBit) != 0;
        }
    }

    public record MemoryHeap(long size, int flags) {}

    public record MemoryType(int propertyFlags, int heapIndex) {}

    public long largestDeviceLocalHeap() {
        final int largest = largestDeviceLocalHeapIndex();
        return largest < 0 ? 0L : heaps.get(largest).size();
    }

    public int largestDeviceLocalHeapIndex() {
        int largest = -1;
        for (int i = 0; i < heaps.size(); i++) {
            if ((heaps.get(i).flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) == 0) continue;
            if (largest < 0 || heaps.get(i).size() > heaps.get(largest).size()) largest = i;
        }
        return largest;
    }

    public String describe() {
        return String.format(Locale.ROOT, "#%d %s (%s, %04x:%04x), Vulkan %s, %s %s (driverID %d)", index, name, type, vendorId, deviceId, ApiVersion.format(apiVersion), driverName, driverInfo, driverId);
    }
}
