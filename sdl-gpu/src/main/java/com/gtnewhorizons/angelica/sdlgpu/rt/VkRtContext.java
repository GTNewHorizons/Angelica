package com.gtnewhorizons.angelica.sdlgpu.rt;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.rt.RayTracing;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VKCapabilitiesDevice;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.VK_API_VERSION_1_2;

/** SDL owns the instance and the device: never destroy them here. */
public final class VkRtContext {
    private static final Tracy.ZoneId Z_SUBMIT = Tracy.zoneId("rtSubmit");
    public final VkPhysicalDevice physicalDevice;
    public final VkDevice device;
    public final VkQueue queue;
    public final int queueFamily;
    public final boolean ownQueue;

    private VkRtContext(VkPhysicalDevice physicalDevice, VkDevice device, VkQueue queue, int queueFamily, boolean ownQueue) {
        this.physicalDevice = physicalDevice;
        this.device = device;
        this.queue = queue;
        this.queueFamily = queueFamily;
        this.ownQueue = ownQueue;
    }

    static long realLoader() {
        return VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr");
    }

    static VkRtContext adopt(VkRtShim.Info info) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkApplicationInfo app = VkApplicationInfo.calloc(stack).sType$Default().apiVersion(VK_API_VERSION_1_2);
            final VkInstance instance = new VkInstance(info.instance(), VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app));
            final VkPhysicalDevice physicalDevice = new VkPhysicalDevice(info.physicalDevice(), instance);

            final PointerBuffer extensions = stack.mallocPointer(VkRtDeviceOptions.EXTENSIONS.length);
            for (final String extension : VkRtDeviceOptions.EXTENSIONS) extensions.put(stack.ASCII(extension));
            extensions.flip();
            final VkDevice device = new VkDevice(info.device(), physicalDevice, VkDeviceCreateInfo.calloc(stack).sType$Default().ppEnabledExtensionNames(extensions), VK_API_VERSION_1_2);

            final VKCapabilitiesDevice caps = device.getCapabilities();
            if (caps.vkCreateAccelerationStructureKHR == NULL || caps.vkCmdBuildAccelerationStructuresKHR == NULL || caps.vkGetBufferDeviceAddress == NULL) {
                throw new IllegalStateException("acceleration structure entry points are missing on the SDL device");
            }

            final boolean ownQueue = info.queueCount() >= 2 && "own".equals(System.getProperty(RayTracing.QUEUE_KEY));
            final PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, info.queueFamily(), ownQueue ? 1 : 0, pQueue);
            if (pQueue.get(0) == NULL) throw new IllegalStateException("vkGetDeviceQueue returned no queue");
            return new VkRtContext(physicalDevice, device, new VkQueue(pQueue.get(0), device), info.queueFamily(), ownQueue);
        }
    }

    static void barrier(VkCommandBuffer commands, MemoryStack stack) {
        final VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack).sType$Default()
            .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR)
            .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR | VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR);
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
            VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, barrier, null, null);
    }

    // Every submit goes through here: the shim's lock keeps it apart from SDL
    public int submit(VkSubmitInfo submit, long fence) {
        Tracy.beginZone(Z_SUBMIT);
        VkRtShim.lock();
        try {
            return vkQueueSubmit(queue, submit, fence);
        } finally {
            VkRtShim.unlock();
            Tracy.endZone();
        }
    }
}
