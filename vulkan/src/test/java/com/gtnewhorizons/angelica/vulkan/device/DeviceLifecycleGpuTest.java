package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class DeviceLifecycleGpuTest {

    private static final int BYTES = 1 << 20;

    @BeforeEach
    void releaseTheSharedInstance() {
        VkRig.closeShared();
    }

    private static final class Version extends TrackedVersion {}

    @Test
    void shutdownWithWorkInFlightLeavesNoObjectOnTheDevice() throws Exception {
        final VulkanProbe.Result result = VkRig.probe(VulkanInstance.Loader.SYSTEM);
        try {
            final VulkanDevice device = VulkanDevice.create(result.instance(), result.physicalDevice(), result.caps());
            final Allocations allocations = new Allocations(device);
            final Recorders recorders = new Recorders(device, allocations, 2, _ -> {});
            final List<Allocations.Buffer> targets = new ArrayList<>();
            final Recorder r = recorders.current();
            for (int i = 0; i < 2; i++) {
                final Allocations.Buffer target = allocations.allocate(BYTES, MemoryClass.DEVICE);
                targets.add(target);
                final StreamingRing.Slice slice = VkRig.slice(r, VkRig.ramp(0, BYTES));
                VkRig.copy(r.uploads().begin(null, new Version(), false), slice.buffer().handle(), slice.offset(), target.handle(), 0L, BYTES);
                recorders.flush(r, "in flight");
            }
            recorders.releaseReadback(recorders.acquireReadback(256));
            final Version version = new Version();
            final Allocations.Buffer parked = allocations.allocate(BYTES, MemoryClass.DEVICE);
            TestThreads.run("dies recording", () -> {
                assertTrue(recorders.current().uses().write(version));
                VK10.vkCmdFillBuffer(recorders.current().commands().cmd(), parked.handle(), 0L, VK10.VK_WHOLE_SIZE, 1);
            });
            recorders.retire(version, () -> allocations.free(parked));

            assertTrue(recorders.shutdown());
            targets.forEach(allocations::free);
            device.destroy();
        } finally {
            result.instance().destroy();
        }
        VkRig.assertNoErrors();
    }
}
