package com.gtnewhorizons.angelica.glsm.suite;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertThrows;

class KnownFailuresTest {

    @Test
    void aTestIsListedOnce() {
        final KnownFailures failures = new KnownFailures();
        failures.bug("one", "BlitSuite.slices");
        assertThrows(IllegalArgumentException.class, () -> failures.missing("two", "BlitSuite.slices"));
    }

    @ParameterizedTest
    @CsvSource({"Apple, Apple M5 Max, 4.1 Metal", "Mesa, llvmpipe, 4.5 Mesa 25.2.8", "AMD, radeonsi, 4.6 Mesa 26.3.2", "NVIDIA Corporation, GeForce, 4.6.0 NVIDIA"})
    void theListOfEveryDriverCanBeMade(String vendor, String renderer, String version) {
        OpenGlKnownFailures.of(vendor, renderer, version);
    }
}
