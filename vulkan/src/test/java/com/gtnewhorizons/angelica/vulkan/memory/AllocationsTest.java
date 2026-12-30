package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllocationsTest {

    @Test
    void theLowerOfTheDeviceLimitAnd32BitsBoundsABuffer() {
        assertEquals(1L << 30, Allocations.maxBufferBytes(1L << 30));
        assertEquals(0xFFFFFFFFL, Allocations.maxBufferBytes(Long.MAX_VALUE));
        final Allocations allocations = Reflect.allocate(Allocations.class);
        Reflect.set(allocations, "maxBufferBytes", 1L << 30);
        final VulkanException e = assertThrows(VulkanException.class, () -> allocations.allocate((1L << 30) + 1L, MemoryClass.DEVICE));
        assertTrue(Vk.isOutOfMemory(e.result()));
    }

    private static boolean isCpuReadable(long mapped, int propertyFlags) {
        return new Allocations.Buffer(1L, 1L, mapped, 64L, MemoryClass.DEVICE, propertyFlags).isCpuReadable();
    }

    @Test
    void memoryIsReadThroughItsMappingOnlyWhenCached() {
        for (int memory : new int[] {0, VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT}) {
            assertFalse(isCpuReadable(16L, memory), "memory " + memory);
            assertTrue(isCpuReadable(16L, memory | VK10.VK_MEMORY_PROPERTY_HOST_CACHED_BIT), "memory " + memory);
            assertFalse(isCpuReadable(0L, memory | VK10.VK_MEMORY_PROPERTY_HOST_CACHED_BIT), "memory " + memory);
        }
    }
}
