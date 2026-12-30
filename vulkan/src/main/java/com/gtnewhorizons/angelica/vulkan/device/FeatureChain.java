package com.gtnewhorizons.angelica.vulkan.device;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Struct;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBaseOutStructure;
import org.lwjgl.vulkan.VkPhysicalDeviceDepthClipControlFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceFaultFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceGraphicsPipelineLibraryFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceImage2DViewOf3DFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceIndexTypeUint8FeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceLineRasterizationFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceMaintenance5FeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceMultiDrawFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDevicePortabilitySubsetFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePresentIdFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePresentWaitFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePrimitiveTopologyListRestartFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceShaderAtomicFloatFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceProvokingVertexFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan11Features;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan12Features;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;

@Accessors(fluent = true)
public final class FeatureChain {

    enum Part {
        CORE(null, stack -> VkPhysicalDeviceFeatures2.calloc(stack).sType$Default()),
        VULKAN_11(null, stack -> VkPhysicalDeviceVulkan11Features.calloc(stack).sType$Default()),
        VULKAN_12(null, stack -> VkPhysicalDeviceVulkan12Features.calloc(stack).sType$Default()),
        VULKAN_13(null, stack -> VkPhysicalDeviceVulkan13Features.calloc(stack).sType$Default()),
        PORTABILITY_SUBSET(DeviceExt.PORTABILITY_SUBSET, stack -> VkPhysicalDevicePortabilitySubsetFeaturesKHR.calloc(stack).sType$Default()),
        DEVICE_FAULT(DeviceExt.DEVICE_FAULT, stack -> VkPhysicalDeviceFaultFeaturesEXT.calloc(stack).sType$Default()),
        PRESENT_ID(DeviceExt.PRESENT_ID, stack -> VkPhysicalDevicePresentIdFeaturesKHR.calloc(stack).sType$Default()),
        PRESENT_WAIT(DeviceExt.PRESENT_WAIT, stack -> VkPhysicalDevicePresentWaitFeaturesKHR.calloc(stack).sType$Default()),
        DEPTH_CLIP_CONTROL(DeviceExt.DEPTH_CLIP_CONTROL, stack -> VkPhysicalDeviceDepthClipControlFeaturesEXT.calloc(stack).sType$Default()),
        PROVOKING_VERTEX(DeviceExt.PROVOKING_VERTEX, stack -> VkPhysicalDeviceProvokingVertexFeaturesEXT.calloc(stack).sType$Default()),
        INDEX_TYPE_UINT8(DeviceExt.INDEX_TYPE_UINT8, stack -> VkPhysicalDeviceIndexTypeUint8FeaturesKHR.calloc(stack).sType$Default()),
        LINE_RASTERIZATION(DeviceExt.LINE_RASTERIZATION, stack -> VkPhysicalDeviceLineRasterizationFeaturesKHR.calloc(stack).sType$Default()),
        MAINTENANCE_5(DeviceExt.MAINTENANCE_5, stack -> VkPhysicalDeviceMaintenance5FeaturesKHR.calloc(stack).sType$Default()),
        IMAGE_2D_VIEW_OF_3D(DeviceExt.IMAGE_2D_VIEW_OF_3D, stack -> VkPhysicalDeviceImage2DViewOf3DFeaturesEXT.calloc(stack).sType$Default()),
        GRAPHICS_PIPELINE_LIBRARY(DeviceExt.GRAPHICS_PIPELINE_LIBRARY, stack -> VkPhysicalDeviceGraphicsPipelineLibraryFeaturesEXT.calloc(stack).sType$Default()),
        SWAPCHAIN_MAINTENANCE_1(DeviceExt.SWAPCHAIN_MAINTENANCE_1, stack -> VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT.calloc(stack).sType$Default()),
        NON_SEAMLESS_CUBE_MAP(DeviceExt.NON_SEAMLESS_CUBE_MAP, stack -> VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT.calloc(stack).sType$Default()),
        PRIMITIVE_TOPOLOGY_LIST_RESTART(DeviceExt.PRIMITIVE_TOPOLOGY_LIST_RESTART, stack -> VkPhysicalDevicePrimitiveTopologyListRestartFeaturesEXT.calloc(stack).sType$Default()),
        MULTI_DRAW(DeviceExt.MULTI_DRAW, stack -> VkPhysicalDeviceMultiDrawFeaturesEXT.calloc(stack).sType$Default()),
        SHADER_ATOMIC_FLOAT(DeviceExt.SHADER_ATOMIC_FLOAT, stack -> VkPhysicalDeviceShaderAtomicFloatFeaturesEXT.calloc(stack).sType$Default());

        final @Nullable DeviceExt extension;
        private final Function<MemoryStack, Struct<?>> creator;

        Part(@Nullable DeviceExt extension, Function<MemoryStack, Struct<?>> creator) {
            this.extension = extension;
            this.creator = creator;
        }
    }

    private static final Part[] PARTS = Part.values();

    @Getter private final VkPhysicalDeviceFeatures2 head;
    private final Set<DeviceExt> extensions;
    private final long[] parts = new long[PARTS.length];

    FeatureChain(MemoryStack stack, Set<DeviceExt> extensions) {
        this.extensions = extensions;
        head = (VkPhysicalDeviceFeatures2) Part.CORE.creator.apply(stack);
        parts[Part.CORE.ordinal()] = head.features().address();
        for (Part part : PARTS) {
            if (part != Part.CORE && (part.extension == null || carries(part.extension))) parts[part.ordinal()] = link(head, part.creator.apply(stack)).address();
        }
    }

    static <T extends Struct<?>> T link(Struct<?> head, T struct) {
        MemoryUtil.memPutAddress(struct.address() + VkBaseOutStructure.PNEXT, MemoryUtil.memGetAddress(head.address() + VkBaseOutStructure.PNEXT));
        MemoryUtil.memPutAddress(head.address() + VkBaseOutStructure.PNEXT, struct.address());
        return struct;
    }

    public Set<DeviceFeature> supported() {
        final Set<DeviceFeature> out = EnumSet.noneOf(DeviceFeature.class);
        for (DeviceFeature feature : DeviceFeature.values()) {
            if (feature.isSupported(this)) out.add(feature);
        }
        return out;
    }

    boolean has(Part part, int offset) {
        return MemoryUtil.memGetInt(parts[part.ordinal()] + offset) != VK10.VK_FALSE;
    }

    void enable(Part part, int offset) {
        MemoryUtil.memPutInt(parts[part.ordinal()] + offset, VK10.VK_TRUE);
    }

    boolean carries(DeviceExt extension) {
        return extensions.contains(extension);
    }
}
