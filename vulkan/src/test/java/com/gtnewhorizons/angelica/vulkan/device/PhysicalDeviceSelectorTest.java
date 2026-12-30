package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import com.gtnewhorizons.angelica.vulkan.device.PhysicalDeviceSelector.Options;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhysicalDeviceSelectorTest {

    private static final Options WINDOWED = new Options("", false, true);
    private static final Options HEADLESS = new Options("", false, false);

    private static Options override(String device) {
        return new Options(device, false, true);
    }

    private static List<String> missing(Candidates.Builder device) {
        return PhysicalDeviceSelector.evaluate(device.build(), WINDOWED).missing();
    }

    private static int chosen(List<DeviceCandidate> devices, Options options) {
        return PhysicalDeviceSelector.select(devices, options).candidate().index();
    }

    private static String refusal(List<DeviceCandidate> devices, Options options) {
        return assertThrows(VulkanUnavailableException.class, () -> PhysicalDeviceSelector.select(devices, options)).getMessage();
    }

    @Test
    void prefersDiscreteThenTheLargestDeviceLocalHeap() {
        final int deviceLocal = VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
        final DeviceCandidate integrated = Candidates.usable(0, "iGPU").type(DeviceCandidate.Type.INTEGRATED).onlyMemory(32L << 30, deviceLocal).build();
        final DeviceCandidate small = Candidates.usable(1, "Small dGPU").onlyMemory(4L << 30, deviceLocal).build();
        final DeviceCandidate big = Candidates.usable(2, "Big dGPU").onlyMemory(1L << 30, deviceLocal).memory(24L << 30, deviceLocal).build();
        final DeviceCandidate virtual = Candidates.usable(3, "vGPU").type(DeviceCandidate.Type.VIRTUAL).build();

        assertEquals(2, chosen(List.of(integrated, small, big, virtual), WINDOWED));
        assertEquals(0, chosen(List.of(virtual, integrated), WINDOWED));
    }

    @Test
    void overrideByIndexAndByNameSubstring() {
        final List<DeviceCandidate> devices = List.of(Candidates.usable(0, "NVIDIA GeForce RTX 4090").build(), Candidates.usable(1, "AMD Radeon Graphics").type(DeviceCandidate.Type.INTEGRATED).build());
        assertEquals(1, chosen(devices, override("1")));
        assertEquals(1, chosen(devices, override(" radeon ")));
        assertEquals(0, chosen(devices, override("4090")));
        assertEquals("no usable Vulkan device: angelica.vulkan.device=doesnotexist matches none of [NVIDIA GeForce RTX 4090, AMD Radeon Graphics]", refusal(devices, override("doesnotexist")));
    }

    @Test
    void overrideMatchingARejectedDeviceFailsInsteadOfPickingAnother() {
        final List<DeviceCandidate> devices = List.of(Candidates.usable(0, "Good GPU").build(), Candidates.usable(1, "Weak GPU").colorAttachments(4).build());
        assertEquals("no usable Vulkan device: Weak GPU lacks maxColorAttachments 4 < 8", refusal(devices, override("weak")));
    }

    @Test
    void noDevicesIsItsOwnResult() {
        assertEquals("no usable Vulkan device: the driver lists none", refusal(List.of(), WINDOWED));
    }

    @Test
    void everyMissingItemIsListed() {
        final Candidates.Builder device = Candidates.usable(0, "poor").without(DeviceExt.SWAPCHAIN).without(DeviceFeature.DUAL_SRC_BLEND).colorAttachments(4)
            .families(new QueueFamily(0, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, false)).type(DeviceCandidate.Type.CPU);
        assertEquals(List.of("VK_KHR_swapchain", "dualSrcBlend", "maxColorAttachments 4 < 8", "graphics and compute queue that can present", "angelica.vulkan.allowCpuDevice=true for a CPU device"), missing(device));
        assertEquals(PhysicalDeviceSelector.NO_FAMILY, PhysicalDeviceSelector.evaluate(device.build(), WINDOWED).graphicsFamily());
    }

    @Test
    void headlessNeedsNeitherSwapchainNorPresentation() {
        final Candidates.Builder device = Candidates.usable(0, "headless").without(DeviceExt.SWAPCHAIN).families(new QueueFamily(0, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, false));
        assertTrue(PhysicalDeviceSelector.evaluate(device.build(), HEADLESS).accepted());
    }

    @Test
    void below13OnlyTheVersionIsReported() {
        final DeviceCandidate old = Candidates.complete().without(DeviceExt.SWAPCHAIN).api(VK12.VK_API_VERSION_1_2).build();
        assertEquals("no usable Vulkan device: complete lacks Vulkan 1.3 (its driver supports 1.2.0)", refusal(List.of(old), WINDOWED));
    }

    @Test
    void optionalFeaturesNeverReject() {
        final Candidates.Builder device = Candidates.usable(0, "MoltenVK");
        assertEquals(List.of(), missing(device.without(DeviceFeature.GEOMETRY_SHADER).without(DeviceFeature.LOGIC_OP).without(DeviceFeature.TRIANGLE_FANS)));
    }

    @Test
    void cpuDevicesNeedTheOptIn() {
        final Candidates.Builder llvmpipe = Candidates.usable(0, "llvmpipe").type(DeviceCandidate.Type.CPU);
        assertEquals(List.of("angelica.vulkan.allowCpuDevice=true for a CPU device"), missing(llvmpipe));
        assertTrue(PhysicalDeviceSelector.evaluate(llvmpipe.build(), new Options("", true, true)).accepted());
    }

    @Test
    void graphicsFamilyNeedsComputeAndPresentation() {
        final QueueFamily graphicsOnly = new QueueFamily(0, VK10.VK_QUEUE_GRAPHICS_BIT, 64, true);
        final QueueFamily noPresentation = new QueueFamily(1, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, false);
        final QueueFamily usable = new QueueFamily(2, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, true);
        final QueueFamily second = new QueueFamily(3, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, true);

        assertEquals(2, PhysicalDeviceSelector.graphicsFamily(List.of(graphicsOnly, noPresentation, usable, second), true));
        assertEquals(PhysicalDeviceSelector.NO_FAMILY, PhysicalDeviceSelector.graphicsFamily(List.of(graphicsOnly), true));
    }
}
