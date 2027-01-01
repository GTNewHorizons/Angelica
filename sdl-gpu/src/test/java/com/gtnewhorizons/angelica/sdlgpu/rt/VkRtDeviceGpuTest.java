package com.gtnewhorizons.angelica.sdlgpu.rt;

import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("vkrt-device")
class VkRtDeviceGpuTest {
    // CI has a driver with ray queries, so a skipped test there would hide a broken shim
    private static final boolean REQUIRED = Boolean.getBoolean("angelica.vkrt.test.required");

    @BeforeAll
    static void initSdl() {
        assumeTrue(VkRtShim.supported(), "no shim for this platform");
        SdlTestRig.initSdlVideo();
    }

    @Test
    void selfTestPassesAndTheDeviceCanBeRecreated() {
        for (int round = 1; round <= 2; round++) {
            final Device device = new Device();
            assertTrue(device.createDevice(), "no SDL GPU device on this machine");
            try {
                VkRt.deviceCreated(device.getDevice(), device.getDriverName(), device.getDeviceName());
                final int status = VkRtShim.info().status();
                if (!REQUIRED) assumeFalse(status == 4 || status == 6, "this GPU has no ray queries");
                assertNotNull(VkRt.context(), "round " + round + ": " + VkRtShim.describe(status) + ", see the log");
            } finally {
                device.destroyDevice();
            }
            assertNull(VkRt.context());
        }
    }
}
