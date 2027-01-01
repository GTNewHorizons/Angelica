package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.CaptureGate;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkQueue;

import java.util.List;

@Accessors(fluent = true)
@Getter
public final class VulkanDevice {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private final VkDevice handle;
    private final VkCaps caps;
    private final VkQueue graphicsQueue;
    private final long allocator;

    private VulkanDevice(VkDevice handle, VkCaps caps, VkQueue graphicsQueue, long allocator) {
        this.handle = handle;
        this.caps = caps;
        this.graphicsQueue = graphicsQueue;
        this.allocator = allocator;
    }

    public static VulkanDevice create(VulkanInstance instance, VkPhysicalDevice physicalDevice, VkCaps caps) {
        VkDevice device;
        try {
            device = createHandle(physicalDevice, caps);
        } catch (VulkanUnavailableException e) {
            if (caps.granted().isEmpty()) throw e;
            LOG.error("The Vulkan device is made without the requests of mods: {}", e.getMessage());
            caps.granted().forEach(request -> request.problem = e.getMessage());
            caps.granted(List.of());
            device = createHandle(physicalDevice, caps);
        }
        final VulkanDevice created;
        boolean complete = false;
        try {
            created = new VulkanDevice(device, caps, queue(device, caps.graphicsFamily()), createAllocator(instance, physicalDevice, device, caps));
            complete = true;
        } finally {
            if (!complete) VK10.vkDestroyDevice(device, null);
        }
        DeviceLossReporter.attach(created);
        if (instance.debugUtils() && (SystemProperties.VULKAN_DEBUG || CaptureGate.enabledAtStartup())) DebugNames.enable(device);
        LOG.info("Vulkan device created: graphics queue family {}", caps.graphicsFamily());
        return created;
    }

    private static VkDevice createHandle(VkPhysicalDevice physicalDevice, VkCaps caps) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDeviceQueueCreateInfo.Buffer queues = VkDeviceQueueCreateInfo.calloc(1, stack);
            queues.get(0).sType$Default().queueFamilyIndex(caps.graphicsFamily()).pQueuePriorities(stack.floats(1.0f));

            final VkDeviceCreateInfo info = VkDeviceCreateInfo.calloc(stack)
                .sType$Default()
                .pNext(caps.enabledFeatures(stack).head().address())
                .pQueueCreateInfos(queues)
                .ppEnabledExtensionNames(ExtensionNames.utf8Array(stack, caps.enabledExtensionNames()));
            final PointerBuffer pDevice = stack.mallocPointer(1);
            VulkanUnavailableException.checkDriver(VK10.vkCreateDevice(physicalDevice, info, null, pDevice), "vkCreateDevice");
            return new VkDevice(pDevice.get(0), physicalDevice, info, VK13.VK_API_VERSION_1_3);
        }
    }

    private static long createAllocator(VulkanInstance instance, VkPhysicalDevice physicalDevice, VkDevice device, VkCaps caps) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaVulkanFunctions functions = VmaVulkanFunctions.calloc(stack).set(instance.handle(), device);
            final VmaAllocatorCreateInfo info = VmaAllocatorCreateInfo.calloc(stack)
                .flags(caps.enabled(DeviceExt.MEMORY_BUDGET) ? Vma.VMA_ALLOCATOR_CREATE_EXT_MEMORY_BUDGET_BIT : 0)
                .physicalDevice(physicalDevice)
                .device(device)
                .pVulkanFunctions(functions)
                .instance(instance.handle())
                .vulkanApiVersion(VK13.VK_API_VERSION_1_3);
            final PointerBuffer pAllocator = stack.mallocPointer(1);
            VulkanUnavailableException.checkDriver(Vma.vmaCreateAllocator(info, pAllocator), "vmaCreateAllocator");
            return pAllocator.get(0);
        }
    }

    private static VkQueue queue(VkDevice device, int family) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PointerBuffer pQueue = stack.mallocPointer(1);
            VK10.vkGetDeviceQueue(device, family, 0, pQueue);
            return new VkQueue(pQueue.get(0), device);
        }
    }

    public void destroy() {
        try {
            Vk.check(VK10.vkDeviceWaitIdle(handle), "vkDeviceWaitIdle");
        } catch (RuntimeException | GpuDeviceLostError e) {
            LOG.error("Destroying the Vulkan device without knowing that it is idle", e);
        }
        DeviceLossReporter.detach();
        DebugNames.enable(null);
        Vma.vmaDestroyAllocator(allocator);
        VK10.vkDestroyDevice(handle, null);
    }
}
