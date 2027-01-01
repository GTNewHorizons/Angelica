package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest.Feature;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkPhysicalDeviceBufferDeviceAddressFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@Tag("vk-rig")
class DeviceRequestGpuTest {

    private static final boolean ALL_OFF = "all".equals(SystemProperties.VULKAN_DISABLED_EXTENSIONS);

    @BeforeEach
    void releaseTheSharedInstance() {
        VkRig.closeShared();
    }

    private static void assertRefused(String why, DeviceRequest request) {
        assertTrue(request.problem != null && request.problem.contains(why), () -> "expected '" + why + "', got " + request.problem);
        assertNull(request.access);
    }

    @Test
    void aRequestIsGrantedWholeOrSaysWhyNot() {
        final DeviceRequest plain = new DeviceRequest("plain");
        final DeviceRequest unknown = new DeviceRequest("unknown");
        unknown.extensions.add("VK_ANGELICA_none");
        final DeviceRequest promoted = new DeviceRequest("promoted");
        promoted.features.add(new Feature(VK12.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES, VkPhysicalDeviceBufferDeviceAddressFeatures.SIZEOF, VkPhysicalDeviceBufferDeviceAddressFeatures.BUFFERDEVICEADDRESS));
        final DeviceRequest wrong = new DeviceRequest("wrong");
        wrong.features.add(new Feature(VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, VkPhysicalDeviceFeatures2.SIZEOF, 3));
        assertTrue(wrong.mistake().contains("does not name a field"));
        final VulkanProbe.Result probe = VkRig.probe(VulkanInstance.Loader.SYSTEM, List.of(plain, unknown, promoted));
        try {
            if (ALL_OFF) {
                assertRefused("disableExtension=all", plain);
                return;
            }
            assertRefused("VK_ANGELICA_none", unknown);
            assertRefused("VkPhysicalDeviceVulkan12Features", promoted);
            assertEquals(List.of(plain), probe.caps().granted());
            assertNull(plain.problem);
            assertTrue(probe.caps().enabledExtensionNames().stream().allMatch(name -> DeviceExt.byToken(name) != null), "a refused request changed the device");
        } finally {
            probe.instance().destroy();
        }
        DeviceRequests.close();
        final DeviceRequest late = new DeviceRequest("late");
        DeviceRequests.submit(late);
        assertRefused("after the window was created", late);
    }

    @Test
    void aDeviceThatCannotBeMadeWithRequestsIsMadeWithout() {
        assumeFalse(ALL_OFF, "nothing is granted");
        final DeviceRequest request = new DeviceRequest("test");
        final VulkanProbe.Result probe = VkRig.probe(VulkanInstance.Loader.SYSTEM, List.of(request));
        try {
            final List<String> usual = probe.caps().enabledExtensionNames();
            request.extensions.add("VK_ANGELICA_none");
            VulkanDevice.create(probe.instance(), probe.physicalDevice(), probe.caps()).destroy();
            assertEquals(usual, probe.caps().enabledExtensionNames());
            assertEquals(List.of(), probe.caps().granted());
            assertRefused("vkCreateDevice", request);
        } finally {
            probe.instance().destroy();
        }
        VkRig.drainErrors();
    }
}
