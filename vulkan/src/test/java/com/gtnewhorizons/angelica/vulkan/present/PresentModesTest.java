package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.vulkan.KHRSurface;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PresentModesTest {

    private static final int FIFO = KHRSurface.VK_PRESENT_MODE_FIFO_KHR;
    private static final int IMMEDIATE = KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR;
    private static final int MAILBOX = KHRSurface.VK_PRESENT_MODE_MAILBOX_KHR;

    @ParameterizedTest(name = "{0} with FIFO and {1}")
    @CsvSource({
        "ON, " + IMMEDIATE + ", " + FIFO + ", ON",
        "ON, " + MAILBOX + ", " + FIFO + ", ON",
        "OFF, " + IMMEDIATE + ", " + IMMEDIATE + ", OFF",
        "OFF, " + MAILBOX + ", " + FIFO + ", ON",
        "MAILBOX, " + MAILBOX + ", " + MAILBOX + ", MAILBOX",
        "MAILBOX, " + IMMEDIATE + ", " + FIFO + ", ON"})
    void aModeTheSurfaceLacksIsFifo(VSyncMode wanted, int offered, int mode, VSyncMode effect) {
        assertEquals(mode, PresentModes.choose(wanted, Set.of(FIFO, offered)::contains));
        assertEquals(effect, PresentModes.effective(wanted, Set.of(FIFO, offered)::contains));
    }
}
