package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.Limits;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkPhysicalDeviceDriverProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceGraphicsPipelineLibraryPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceLimits;
import org.lwjgl.vulkan.VkPhysicalDeviceMaintenance4Properties;
import org.lwjgl.vulkan.VkPhysicalDeviceMultiDrawPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDevicePortabilitySubsetPropertiesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;
import org.lwjgl.vulkan.VkPhysicalDeviceProvokingVertexPropertiesEXT;

import java.util.Set;

@Accessors(fluent = true)
public final class PropertyChain {

    @Getter private final VkPhysicalDeviceProperties2 head;
    @Getter private final VkPhysicalDeviceDriverProperties driver;
    private final VkPhysicalDeviceMaintenance4Properties maintenance4;
    private final @Nullable VkPhysicalDeviceGraphicsPipelineLibraryPropertiesEXT pipelineLibrary;
    private final @Nullable VkPhysicalDevicePortabilitySubsetPropertiesKHR portability;
    private final @Nullable VkPhysicalDeviceProvokingVertexPropertiesEXT provokingVertex;
    private final @Nullable VkPhysicalDeviceMultiDrawPropertiesEXT multiDraw;

    PropertyChain(MemoryStack stack, Set<DeviceExt> extensions) {
        head = VkPhysicalDeviceProperties2.calloc(stack).sType$Default();
        driver = FeatureChain.link(head, VkPhysicalDeviceDriverProperties.calloc(stack).sType$Default());
        maintenance4 = FeatureChain.link(head, VkPhysicalDeviceMaintenance4Properties.calloc(stack).sType$Default());
        pipelineLibrary = extensions.contains(DeviceExt.GRAPHICS_PIPELINE_LIBRARY) ? FeatureChain.link(head, VkPhysicalDeviceGraphicsPipelineLibraryPropertiesEXT.calloc(stack).sType$Default()) : null;
        portability = extensions.contains(DeviceExt.PORTABILITY_SUBSET) ? FeatureChain.link(head, VkPhysicalDevicePortabilitySubsetPropertiesKHR.calloc(stack).sType$Default()) : null;
        provokingVertex = extensions.contains(DeviceExt.PROVOKING_VERTEX) ? FeatureChain.link(head, VkPhysicalDeviceProvokingVertexPropertiesEXT.calloc(stack).sType$Default()) : null;
        multiDraw = extensions.contains(DeviceExt.MULTI_DRAW) ? FeatureChain.link(head, VkPhysicalDeviceMultiDrawPropertiesEXT.calloc(stack).sType$Default()) : null;
    }

    public Limits limits() {
        final VkPhysicalDeviceLimits l = head.properties().limits();
        return new Limits(
            clamp(l.maxImageDimension1D()),
            clamp(l.maxImageDimension2D()),
            clamp(l.maxImageDimension3D()),
            clamp(l.maxImageDimensionCube()),
            clamp(l.maxImageArrayLayers()),
            clamp(l.maxUniformBufferRange()),
            Integer.toUnsignedLong(l.maxStorageBufferRange()),
            clamp(l.maxPerStageDescriptorSamplers()),
            clamp(l.maxPerStageDescriptorUniformBuffers()),
            clamp(l.maxPerStageDescriptorStorageBuffers()),
            clamp(l.maxPerStageDescriptorSampledImages()),
            clamp(l.maxPerStageDescriptorStorageImages()),
            clamp(l.maxPerStageResources()),
            clamp(l.maxDescriptorSetUniformBuffersDynamic()),
            clamp(l.maxVertexInputAttributeOffset()),
            clamp(l.maxVertexInputBindingStride()),
            portability == null ? 1 : clamp(portability.minVertexInputBindingStrideAlignment()),
            clamp(l.maxColorAttachments()),
            clamp(l.maxComputeWorkGroupInvocations()),
            clamp(l.maxDrawIndirectCount()),
            clamp(l.maxViewportDimensions(0)),
            clamp(l.maxViewportDimensions(1)),
            Math.toIntExact(l.minUniformBufferOffsetAlignment()),
            Math.toIntExact(l.minStorageBufferOffsetAlignment()),
            l.maxSamplerAnisotropy(),
            l.maxSamplerLodBias(),
            clamp(l.maxSamplerAllocationCount()),
            l.lineWidthRange(0),
            l.lineWidthRange(1),
            l.pointSizeRange(0),
            l.pointSizeRange(1),
            l.timestampPeriod(),
            IntArrayList.wrap(new int[] {clamp(l.maxComputeWorkGroupCount(0)), clamp(l.maxComputeWorkGroupCount(1)), clamp(l.maxComputeWorkGroupCount(2))}),
            IntArrayList.wrap(new int[] {clamp(l.maxComputeWorkGroupSize(0)), clamp(l.maxComputeWorkGroupSize(1)), clamp(l.maxComputeWorkGroupSize(2))}),
            clamp(l.maxComputeSharedMemorySize()),
            pipelineLibrary != null && pipelineLibrary.graphicsPipelineLibraryFastLinking(),
            pipelineLibrary != null && pipelineLibrary.graphicsPipelineLibraryIndependentInterpolationDecoration(),
            provokingVertex != null && provokingVertex.provokingVertexModePerPipeline(),
            clamp(l.maxDescriptorSetSamplers()),
            clamp(l.maxDescriptorSetUniformBuffers()),
            clamp(l.maxDescriptorSetStorageBuffers()),
            clamp(l.maxDescriptorSetSampledImages()),
            clamp(l.maxDescriptorSetStorageImages()),
            clamp(l.maxVertexOutputComponents()),
            clamp(l.maxGeometryInputComponents()),
            clamp(l.maxGeometryOutputComponents()),
            clamp(l.maxFragmentInputComponents()),
            clamp(l.maxFragmentDualSrcAttachments()),
            clamp(l.maxFragmentCombinedOutputResources()),
            clamp(l.maxClipDistances()),
            clamp(l.maxTexelBufferElements()),
            Math.toIntExact(l.minTexelBufferOffsetAlignment()),
            maintenance4.maxBufferSize() < 0L ? Long.MAX_VALUE : maintenance4.maxBufferSize(),
            multiDraw == null ? 0 : clamp(multiDraw.maxMultiDrawCount()));
    }

    private static int clamp(int unsigned) {
        return unsigned < 0 ? Integer.MAX_VALUE : unsigned;
    }
}
