package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryHeap;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.MemoryType;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import com.gtnewhorizons.angelica.vulkan.device.PhysicalDeviceSelector.Verdict;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkMemoryHeap;
import org.lwjgl.vulkan.VkMemoryType;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueueFamilyProperties;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class VulkanProbe {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private VulkanProbe() {}

    public record Result(VulkanInstance instance, VkPhysicalDevice physicalDevice, VkCaps caps) {}

    public static Result run(VulkanInstance.Loader loader) {
        final VulkanInstance instance = VulkanInstance.create(loader);
        try {
            return select(instance);
        } catch (Throwable t) {
            instance.destroy();
            throw t;
        }
    }

    private static Result select(VulkanInstance instance) {
        final DisabledPaths disabled = DisabledPaths.parse(SystemProperties.VULKAN_DISABLED_EXTENSIONS, LOG::warn);
        final List<VkPhysicalDevice> devices = physicalDevices(instance);
        final List<DeviceCandidate> candidates = new ArrayList<>(devices.size());
        for (int i = 0; i < devices.size(); i++) {
            candidates.add(describe(i, devices.get(i), instance));
        }

        final boolean presentable = instance.hasSurface();
        final Verdict verdict = PhysicalDeviceSelector.select(candidates, new PhysicalDeviceSelector.Options(SystemProperties.VULKAN_DEVICE, SystemProperties.VULKAN_ALLOW_CPU_DEVICE, presentable));
        final VkCaps caps = VkCaps.build(verdict.candidate(), verdict.graphicsFamily(), disabled, presentable, instance.hasSurfaceMaintenance1());
        caps.logSummary(LOG);
        return new Result(instance, devices.get(verdict.candidate().index()), caps);
    }

    private static List<VkPhysicalDevice> physicalDevices(VulkanInstance instance) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer count = stack.mallocInt(1);
            VulkanUnavailableException.checkDriver(VK10.vkEnumeratePhysicalDevices(instance.handle(), count, null), "vkEnumeratePhysicalDevices");
            final PointerBuffer handles = stack.mallocPointer(count.get(0));
            if (count.get(0) > 0) {
                VulkanUnavailableException.checkDriver(VK10.vkEnumeratePhysicalDevices(instance.handle(), count, handles), "vkEnumeratePhysicalDevices");
            }
            final List<VkPhysicalDevice> out = new ArrayList<>(count.get(0));
            for (int i = 0; i < count.get(0); i++) {
                out.add(new VkPhysicalDevice(handles.get(i), instance.handle()));
            }
            return out;
        }
    }

    private static DeviceCandidate describe(int index, VkPhysicalDevice device, VulkanInstance instance) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkPhysicalDeviceProperties basic = VkPhysicalDeviceProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceProperties(device, basic);
            final int apiVersion = basic.apiVersion();
            final boolean queryable = ApiVersion.atLeast(apiVersion, VK13.VK_API_VERSION_1_3);
            final Map<DeviceExt, String> extensions = DeviceExt.listedIn(queryable ? ExtensionNames.ofDevice(device) : Set.of());

            final PropertyChain properties = new PropertyChain(stack, extensions.keySet());
            if (queryable) VK11.vkGetPhysicalDeviceProperties2(device, properties.head());
            else VK10.vkGetPhysicalDeviceProperties(device, properties.head().properties());
            final VkPhysicalDeviceProperties props = properties.head().properties();

            Set<DeviceFeature> features = Set.of();
            if (queryable) {
                final FeatureChain chain = new FeatureChain(stack, extensions.keySet());
                VK11.vkGetPhysicalDeviceFeatures2(device, chain.head());
                features = chain.supported();
            }

            final VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceMemoryProperties(device, memory);
            final List<MemoryHeap> heaps = new ArrayList<>(memory.memoryHeapCount());
            for (int i = 0; i < memory.memoryHeapCount(); i++) {
                final VkMemoryHeap heap = memory.memoryHeaps().get(i);
                heaps.add(new MemoryHeap(heap.size(), heap.flags()));
            }
            final List<MemoryType> types = new ArrayList<>(memory.memoryTypeCount());
            for (int i = 0; i < memory.memoryTypeCount(); i++) {
                final VkMemoryType type = memory.memoryTypes().get(i);
                types.add(new MemoryType(type.propertyFlags(), type.heapIndex()));
            }

            return new DeviceCandidate(index, props.deviceNameString(), DeviceCandidate.Type.of(props.deviceType()), apiVersion, props.vendorID(),
                props.deviceID(), queryable ? properties.driver().driverID() : 0, queryable ? properties.driver().driverNameString() : "",
                queryable ? properties.driver().driverInfoString() : "", extensions, features, properties.limits(),
                queueFamilies(device, instance), heaps, types);
        }
    }

    private static List<QueueFamily> queueFamilies(VkPhysicalDevice device, VulkanInstance instance) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer count = stack.mallocInt(1);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(device, count, null);
            final VkQueueFamilyProperties.Buffer props = VkQueueFamilyProperties.calloc(count.get(0), stack);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(device, count, props);
            final List<QueueFamily> out = new ArrayList<>(count.get(0));
            for (int i = 0; i < count.get(0); i++) {
                final VkQueueFamilyProperties p = props.get(i);
                final boolean present = instance.hasSurface() && (p.queueFlags() & VK10.VK_QUEUE_GRAPHICS_BIT) != 0 && SDLVulkan.SDL_Vulkan_GetPresentationSupport(instance.handle(), device, i);
                out.add(new QueueFamily(i, p.queueFlags(), p.timestampValidBits(), present));
            }
            return out;
        }
    }
}
