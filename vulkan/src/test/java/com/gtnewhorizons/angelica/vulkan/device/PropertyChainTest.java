package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.Limits;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkBaseOutStructure;
import org.lwjgl.vulkan.VkPhysicalDeviceLimits;
import org.lwjgl.vulkan.VkPhysicalDeviceMaintenance4Properties;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class PropertyChainTest {

    @Test
    void unsignedLimitsNeverTurnNegative() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PropertyChain chain = new PropertyChain(stack, EnumSet.allOf(DeviceExt.class));
            final long limits = chain.head().properties().limits().address();
            MemoryUtil.memPutInt(limits + VkPhysicalDeviceLimits.MAXPERSTAGERESOURCES, 0xFFFFFFFF);
            MemoryUtil.memPutInt(limits + VkPhysicalDeviceLimits.MAXSTORAGEBUFFERRANGE, 0xFFFFFFFF);
            MemoryUtil.memPutLong(limits + VkPhysicalDeviceLimits.MINUNIFORMBUFFEROFFSETALIGNMENT, 256L);
            MemoryUtil.memPutInt(limits + VkPhysicalDeviceLimits.MAXCLIPDISTANCES, 8);
            MemoryUtil.memPutInt(limits + VkPhysicalDeviceLimits.MAXTEXELBUFFERELEMENTS, 65536);
            MemoryUtil.memPutLong(limits + VkPhysicalDeviceLimits.MINTEXELBUFFEROFFSETALIGNMENT, 64L);

            VkBaseOutStructure struct = VkBaseOutStructure.create(chain.head().pNext());
            while (struct.sType() != VK13.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MAINTENANCE_4_PROPERTIES) {
                struct = struct.pNext();
            }
            MemoryUtil.memPutLong(struct.address() + VkPhysicalDeviceMaintenance4Properties.MAXBUFFERSIZE, -1L);

            final Limits read = chain.limits();
            assertEquals(Long.MAX_VALUE, read.maxBufferSize());
            assertEquals(Integer.MAX_VALUE, read.maxPerStageResources());
            assertEquals(0xFFFFFFFFL, read.maxStorageBufferRange());
            assertEquals(256, read.minUniformBufferOffsetAlignment());
            assertEquals(8, read.maxClipDistances());
            assertEquals(65536, read.maxTexelBufferElements());
            assertEquals(64, read.minTexelBufferOffsetAlignment());
        }
    }

    @Test
    void absentExtensionsGiveNeutralLimits() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final Limits read = new PropertyChain(stack, Set.of()).limits();
            assertEquals(1, read.minVertexInputBindingStrideAlignment());
            assertFalse(read.graphicsPipelineLibraryFastLinking());
            assertFalse(read.provokingVertexModePerPipeline());
        }
    }
}
