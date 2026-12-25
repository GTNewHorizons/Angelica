package com.gtnewhorizons.angelica.sdlgpu.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SdlKnownFailuresTest {

    @ParameterizedTest
    @CsvSource({"Metal, false, false", "llvmpipe, false, true", "Apple M5 Max, true, false", "AMD Radeon RX 7900 XTX, false, false", "NVIDIA GeForce, false, true"})
    void theListOfEveryDriverCanBeMade(String device, boolean kosmicKrisp, boolean depthOf24Bits) {
        SdlKnownFailures.of(device, kosmicKrisp, depthOf24Bits);
    }
}
