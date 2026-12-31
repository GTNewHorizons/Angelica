package com.gtnewhorizons.angelica.vulkan.device;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.EXTNonSeamlessCubeMap;
import org.lwjgl.vulkan.EXTDepthClipControl;
import org.lwjgl.vulkan.EXTDeviceFault;
import org.lwjgl.vulkan.EXTExternalMemoryHost;
import org.lwjgl.vulkan.EXTGraphicsPipelineLibrary;
import org.lwjgl.vulkan.EXTImage2dViewOf3d;
import org.lwjgl.vulkan.EXTIndexTypeUint8;
import org.lwjgl.vulkan.EXTLineRasterization;
import org.lwjgl.vulkan.EXTMemoryBudget;
import org.lwjgl.vulkan.EXTMultiDraw;
import org.lwjgl.vulkan.EXTPrimitiveTopologyListRestart;
import org.lwjgl.vulkan.EXTProvokingVertex;
import org.lwjgl.vulkan.EXTShaderAtomicFloat;
import org.lwjgl.vulkan.EXTSwapchainMaintenance1;
import org.lwjgl.vulkan.KHRIndexTypeUint8;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.KHRMaintenance5;
import org.lwjgl.vulkan.KHRPipelineLibrary;
import org.lwjgl.vulkan.KHRPortabilitySubset;
import org.lwjgl.vulkan.KHRPresentId;
import org.lwjgl.vulkan.KHRPresentWait;
import org.lwjgl.vulkan.KHRSwapchain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

@Accessors(fluent = true)
public enum DeviceExt {

    SWAPCHAIN(Use.WINDOW_REQUIRED, KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME),
    PORTABILITY_SUBSET(Use.ENABLE_IF_LISTED, KHRPortabilitySubset.VK_KHR_PORTABILITY_SUBSET_EXTENSION_NAME),

    PIPELINE_LIBRARY(Use.OPTIONAL, KHRPipelineLibrary.VK_KHR_PIPELINE_LIBRARY_EXTENSION_NAME),
    GRAPHICS_PIPELINE_LIBRARY(Use.OPTIONAL, EXTGraphicsPipelineLibrary.VK_EXT_GRAPHICS_PIPELINE_LIBRARY_EXTENSION_NAME),
    DEPTH_CLIP_CONTROL(Use.OPTIONAL, EXTDepthClipControl.VK_EXT_DEPTH_CLIP_CONTROL_EXTENSION_NAME),
    PROVOKING_VERTEX(Use.OPTIONAL, EXTProvokingVertex.VK_EXT_PROVOKING_VERTEX_EXTENSION_NAME),
    INDEX_TYPE_UINT8(Use.OPTIONAL, KHRIndexTypeUint8.VK_KHR_INDEX_TYPE_UINT8_EXTENSION_NAME, EXTIndexTypeUint8.VK_EXT_INDEX_TYPE_UINT8_EXTENSION_NAME),
    LINE_RASTERIZATION(Use.OPTIONAL, KHRLineRasterization.VK_KHR_LINE_RASTERIZATION_EXTENSION_NAME, EXTLineRasterization.VK_EXT_LINE_RASTERIZATION_EXTENSION_NAME),
    MAINTENANCE_5(Use.OPTIONAL, KHRMaintenance5.VK_KHR_MAINTENANCE_5_EXTENSION_NAME),
    IMAGE_2D_VIEW_OF_3D(Use.OPTIONAL, EXTImage2dViewOf3d.VK_EXT_IMAGE_2D_VIEW_OF_3D_EXTENSION_NAME),
    NON_SEAMLESS_CUBE_MAP(Use.OPTIONAL, EXTNonSeamlessCubeMap.VK_EXT_NON_SEAMLESS_CUBE_MAP_EXTENSION_NAME),
    DEVICE_FAULT(Use.OPTIONAL, EXTDeviceFault.VK_EXT_DEVICE_FAULT_EXTENSION_NAME),
    MEMORY_BUDGET(Use.OPTIONAL, EXTMemoryBudget.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME),
    PRIMITIVE_TOPOLOGY_LIST_RESTART(Use.OPTIONAL, EXTPrimitiveTopologyListRestart.VK_EXT_PRIMITIVE_TOPOLOGY_LIST_RESTART_EXTENSION_NAME),
    MULTI_DRAW(Use.OPTIONAL, EXTMultiDraw.VK_EXT_MULTI_DRAW_EXTENSION_NAME),
    EXTERNAL_MEMORY_HOST(Use.OPTIONAL, EXTExternalMemoryHost.VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME),
    SHADER_ATOMIC_FLOAT(Use.OPTIONAL, EXTShaderAtomicFloat.VK_EXT_SHADER_ATOMIC_FLOAT_EXTENSION_NAME),

    PRESENT_ID(Use.WINDOW_OPTIONAL, KHRPresentId.VK_KHR_PRESENT_ID_EXTENSION_NAME),
    PRESENT_WAIT(Use.WINDOW_OPTIONAL, KHRPresentWait.VK_KHR_PRESENT_WAIT_EXTENSION_NAME),
    SWAPCHAIN_MAINTENANCE_1(Use.WINDOW_OPTIONAL, EXTSwapchainMaintenance1.VK_EXT_SWAPCHAIN_MAINTENANCE_1_EXTENSION_NAME);

    public enum Use {
        ENABLE_IF_LISTED,
        WINDOW_REQUIRED,
        WINDOW_OPTIONAL,
        OPTIONAL
    }

    private static final DeviceExt[] VALUES = values();

    @Getter private final Use use;
    @Getter private final String vkName;
    private final @Nullable String alias;

    DeviceExt(Use use, String vkName) {
        this(use, vkName, null);
    }

    DeviceExt(Use use, String vkName, @Nullable String alias) {
        this.use = use;
        this.vkName = vkName;
        this.alias = alias;
    }

    public static Map<DeviceExt, String> listedIn(Set<String> names) {
        final Map<DeviceExt, String> out = new EnumMap<>(DeviceExt.class);
        for (DeviceExt ext : VALUES) {
            if (names.contains(ext.vkName)) out.put(ext, ext.vkName);
            else if (ext.alias != null && names.contains(ext.alias)) out.put(ext, ext.alias);
        }
        return Collections.unmodifiableMap(out);
    }

    static @Nullable DeviceExt byToken(String token) {
        for (DeviceExt ext : VALUES) {
            if (ext.vkName.equalsIgnoreCase(token) || token.equalsIgnoreCase(ext.alias)) return ext;
        }
        return null;
    }
}
