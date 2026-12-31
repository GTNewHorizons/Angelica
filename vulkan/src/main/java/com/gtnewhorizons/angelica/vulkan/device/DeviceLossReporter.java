package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.sync.SubmitHistory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaStatistics;
import org.lwjgl.util.vma.VmaTotalStatistics;
import org.lwjgl.vulkan.EXTDeviceFault;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDeviceFaultAddressInfoKHR;
import org.lwjgl.vulkan.VkDeviceFaultCountsEXT;
import org.lwjgl.vulkan.VkDeviceFaultInfoEXT;
import org.lwjgl.vulkan.VkDeviceFaultVendorInfoKHR;

public final class DeviceLossReporter {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static VulkanDevice device;
    private static SubmitHistory submits;
    private static boolean reported;

    private DeviceLossReporter() {}

    static synchronized void attach(VulkanDevice created) {
        device = created;
        reported = false;
    }

    public static synchronized void attachSubmitHistory(SubmitHistory history) {
        submits = history;
    }

    static synchronized void detach() {
        device = null;
        submits = null;
    }

    public static synchronized GpuDeviceLostError report(String operation) {
        final GpuDeviceLostError error = new GpuDeviceLostError(operation, "VK_ERROR_DEVICE_LOST");
        if (reported) return error;
        reported = true;
        LOG.fatal("Vulkan device lost during {}", operation);
        try {
            logDiagnostics();
        } catch (Throwable t) {
            LOG.error("Collecting device-loss diagnostics failed", t);
        }
        return error;
    }

    private static void logDiagnostics() {
        final VulkanDevice d = device;
        if (d != null) LOG.fatal("  device: {}", d.caps().device().describe());
        final SubmitHistory history = submits;
        if (history != null) {
            LOG.fatal("  last submits (oldest first):");
            for (String line : history.describe()) {
                LOG.fatal("    {}", line);
            }
        }
        if (d == null) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaTotalStatistics stats = VmaTotalStatistics.calloc(stack);
            Vma.vmaCalculateStatistics(d.allocator(), stats);
            final VmaStatistics total = stats.total().statistics();
            LOG.fatal("  VMA: {} blocks ({} bytes), {} allocations ({} bytes)", total.blockCount(), total.blockBytes(), total.allocationCount(), total.allocationBytes());
        }
        if (d.caps().has(DeviceFeature.DEVICE_FAULT)) logDeviceFault(d);
    }

    private static boolean faultQueryFailed(int result) {
        if (result >= VK10.VK_SUCCESS) return false;
        LOG.fatal("  vkGetDeviceFaultInfoEXT failed: {}", Vk.describe(result));
        return true;
    }

    private static void logDeviceFault(VulkanDevice d) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDeviceFaultCountsEXT counts = VkDeviceFaultCountsEXT.calloc(stack).sType$Default();
            if (faultQueryFailed(EXTDeviceFault.vkGetDeviceFaultInfoEXT(d.handle(), counts, null))) return;
            final VkDeviceFaultAddressInfoKHR.Buffer addresses = counts.addressInfoCount() > 0 ? VkDeviceFaultAddressInfoKHR.calloc(counts.addressInfoCount(), stack) : null;
            final VkDeviceFaultVendorInfoKHR.Buffer vendors = counts.vendorInfoCount() > 0 ? VkDeviceFaultVendorInfoKHR.calloc(counts.vendorInfoCount(), stack) : null;
            final VkDeviceFaultInfoEXT info = VkDeviceFaultInfoEXT.calloc(stack).sType$Default().pAddressInfos(addresses).pVendorInfos(vendors);
            counts.vendorBinarySize(0L);
            if (faultQueryFailed(EXTDeviceFault.vkGetDeviceFaultInfoEXT(d.handle(), counts, info))) return;
            LOG.fatal("  device fault: {}", info.descriptionString());
            if (addresses != null) {
                for (VkDeviceFaultAddressInfoKHR a : addresses) {
                    LOG.fatal("    address type {} at 0x{} (precision {})", a.addressType(), Long.toHexString(a.reportedAddress()), a.addressPrecision());
                }
            }
            if (vendors != null) {
                for (VkDeviceFaultVendorInfoKHR v : vendors) {
                    LOG.fatal("    vendor fault {} code 0x{} data 0x{}", v.descriptionString(), Long.toHexString(v.vendorFaultCode()), Long.toHexString(v.vendorFaultData()));
                }
            }
        }
    }
}
