package com.gtnewhorizons.angelica.vulkan.query;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.resource.IdleRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VulkanQueryBackendTest {

    private static final long POOL = 7L;
    private static final int INDEX = 3;
    private static final String TIMESTAMP = "CmdWriteTimestamp2 " + VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT + " " + POOL + " " + INDEX;
    private static final long BUFFER = 9L;
    private static final String FILL = "CmdFillBuffer " + BUFFER + " 0 4";
    private static final String BARRIER = "CmdPipelineBarrier2 " + VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT + "/0 to " + VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT + "/0";

    private static final String TO_COPIES = "CmdPipelineBarrier2 " + VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT + "/" + VK13.VK_ACCESS_2_MEMORY_WRITE_BIT + " to " + VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT
        + "/" + (VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT);

    private static VulkanDevice device(FakeDriver fake, int driver) {
        final VulkanDevice device = Reflect.allocate(VulkanDevice.class);
        Reflect.set(device, "handle", fake.device());
        Reflect.set(device, "caps", TestCaps.driver(driver));
        return device;
    }

    @Test
    void moltenVkIsNotAskedForMoreTimePoolsThanItHas() {
        final AtomicInteger pools = Reflect.getStatic(VulkanQueryBackend.class, "TIME_POOLS");
        final FakeDriver fake = new FakeDriver();
        final VulkanQueryBackend backend = new VulkanQueryBackend(IdleRecorder.create(), null, device(fake, VK12.VK_DRIVER_ID_MOLTENVK));
        final int before = pools.getAndSet(32);
        try {
            for (int i = 0; i < 2; i++) {
                assertThrows(VulkanException.class, () -> backend.createPool(QueryBackend.TIMESTAMP));
            }
            assertEquals(List.of(), fake.take());
            assertEquals(32, pools.get());
        } finally {
            pools.set(before);
        }
    }

    @ParameterizedTest
    @CsvSource({VK12.VK_DRIVER_ID_MESA_RADV + ", false, 0", VK12.VK_DRIVER_ID_MOLTENVK + ", true, 3", VK12.VK_DRIVER_ID_MESA_KOSMICKRISP + ", true, 0", VK12.VK_DRIVER_ID_MESA_LLVMPIPE + ", true, 1"})
    void aTimestampLeavesThePassAndIsCutOffWhereTheDriverNeedsIt(int driver, boolean endsPass, int behind) {
        final FakeDriver fake = new FakeDriver();
        final Recorder recorder = IdleRecorder.create();
        Reflect.set(recorder, "commands", fake.commands());
        fake.commands().cmd();
        fake.take();
        final boolean[] ended = {false};
        fake.commands().renderingBegan(() -> {
            ended[0] = true;
            fake.commands().renderingEnded();
        });

        final VulkanQueryBackend backend = new VulkanQueryBackend(recorder, null, device(fake, driver));
        Reflect.set(backend, "filled", new Allocations.Buffer(BUFFER, 0L, 0L, 4096L, MemoryClass.READBACK, 0));
        backend.writeTimestamp(POOL, INDEX);

        final List<String> expected = switch (behind) {
            case 0 -> List.of(TIMESTAMP);
            case 1 -> List.of(TIMESTAMP, BARRIER);
            default -> List.of(TIMESTAMP, TO_COPIES, FILL, BARRIER);
        };
        assertEquals(endsPass, ended[0], "ends the pass");
        assertEquals(expected, fake.take());
        assertEquals(endsPass, backend.timesOnlyPasses());
        if (!endsPass) return;
        backend.writeTimeBetweenPasses(POOL, INDEX);
        assertEquals(expected, fake.take());
    }
}
