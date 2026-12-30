package com.gtnewhorizons.angelica.vulkan.rig;

import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaTotalStatistics;

public final class LiveAllocations {

    private LiveAllocations() {}

    public static long count(VulkanDevice device) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaTotalStatistics statistics = VmaTotalStatistics.calloc(stack);
            Vma.vmaCalculateStatistics(device.allocator(), statistics);
            return statistics.total().statistics().allocationCount();
        }
    }
}
