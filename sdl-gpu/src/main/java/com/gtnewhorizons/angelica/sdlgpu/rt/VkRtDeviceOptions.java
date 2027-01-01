package com.gtnewhorizons.angelica.sdlgpu.rt;

import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan12Features;

import static org.lwjgl.sdl.SDLGPU.SDL_CreateGPUDeviceWithProperties;
import static org.lwjgl.sdl.SDLGPU.SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER;
import static org.lwjgl.vulkan.VK12.VK_API_VERSION_1_2;

/** SDL only turns on core features, and 3.4.14 checks extensions without enabling them. The shim does both. */
final class VkRtDeviceOptions {
    static final String[] EXTENSIONS = { "VK_KHR_acceleration_structure", "VK_KHR_ray_query", "VK_KHR_deferred_host_operations" };

    private static SDL_GPUVulkanOptions options; // never freed: SDL may keep pointers into it

    private VkRtDeviceOptions() {}

    static long create(int props, boolean storageWrites) {
        if (options == null) options = build();
        VkPhysicalDeviceFeatures.create(options.vulkan_10_physical_device_features())
            .vertexPipelineStoresAndAtomics(storageWrites).fragmentStoresAndAtomics(storageWrites).shaderStorageImageWriteWithoutFormat(storageWrites);
        SDLProperties.SDL_SetPointerProperty(props, SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER, options.address());
        try {
            return SDL_CreateGPUDeviceWithProperties(props);
        } finally {
            SDLProperties.SDL_ClearProperty(props, SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER);
        }
    }

    private static SDL_GPUVulkanOptions build() {
        final VkPhysicalDeviceVulkan12Features features12 = VkPhysicalDeviceVulkan12Features.calloc().sType$Default().bufferDeviceAddress(true);
        final VkPhysicalDeviceFeatures features10 = VkPhysicalDeviceFeatures.calloc().shaderInt64(true);
        final PointerBuffer names = MemoryUtil.memAllocPointer(EXTENSIONS.length);
        for (final String extension : EXTENSIONS) names.put(MemoryUtil.memASCII(extension));
        names.flip();
        return SDL_GPUVulkanOptions.calloc()
            .vulkan_api_version(VK_API_VERSION_1_2)
            .feature_list(features12.address())
            .vulkan_10_physical_device_features(features10.address())
            .device_extension_names(names)
            .device_extension_count(names.remaining());
    }
}
