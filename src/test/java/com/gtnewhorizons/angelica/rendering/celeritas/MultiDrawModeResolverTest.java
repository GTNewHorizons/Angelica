package com.gtnewhorizons.angelica.rendering.celeritas;

import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MultiDrawModeResolverTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "Mesa radeonsi           | true  | false | true  | 4.6 (Core Profile) Mesa 26.3.1      | INDIRECT",
        "Mesa radeonsi, no MDI   | false | false | true  | 4.1 (Core Profile) Mesa 26.3.1      | DIRECT",
        "AMD Windows             | true  | false | true  | 4.6.0 Core Profile Context 24.10.1  | DIRECT",
        "NVIDIA                  | true  | false | false | 4.6.0 NVIDIA 580.95.05              | DIRECT",
        "Intel Windows           | true  | false | false | 4.6.0 - Build 31.0.101.2145         | DIRECT",
        "Intel Mesa              | true  | false | false | 4.6 (Core Profile) Mesa 26.3.1      | DIRECT",
        "Vulkan                  | true  | true  | false | 4.6 (Core Profile) [Vulkan 1.3.0]   | INDIRECT",
        "Vulkan on AMD, no MDI   | true  | false | true  | 4.6 (Core Profile) [Vulkan 1.3.0]   | DIRECT",
    })
    void picksModePerDriver(String name, boolean indirectSupported, boolean backendPrefersIndirect, boolean amd, String glVersion, MultiDrawMode expected) {
        assertEquals(expected, MultiDrawModeResolver.autoMode(indirectSupported, backendPrefersIndirect, amd, glVersion));
    }
}
