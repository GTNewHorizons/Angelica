package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VulkanFeatureRequestTest {
    @Test
    void featureOffsetsMatchLwjglLayout() {
        assertEquals(VkPhysicalDeviceFeatures.SIZEOF, (int) Reflect.getStatic(Device.class, "VK_FEATURES_SIZEOF"));
        assertEquals(VkPhysicalDeviceFeatures.VERTEXPIPELINESTORESANDATOMICS, (int) Reflect.getStatic(Device.class, "VK_FEATURE_VERTEX_PIPELINE_STORES_AND_ATOMICS"));
        assertEquals(VkPhysicalDeviceFeatures.FRAGMENTSTORESANDATOMICS, (int) Reflect.getStatic(Device.class, "VK_FEATURE_FRAGMENT_STORES_AND_ATOMICS"));
        assertEquals(VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEWRITEWITHOUTFORMAT, (int) Reflect.getStatic(Device.class, "VK_FEATURE_SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT"));
        assertEquals(VK10.VK_API_VERSION_1_0, (int) Reflect.getStatic(Device.class, "VK_API_VERSION_1_0"));
    }
}
