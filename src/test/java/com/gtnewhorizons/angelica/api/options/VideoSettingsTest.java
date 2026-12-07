package com.gtnewhorizons.angelica.api.options;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.assertThrows;

class VideoSettingsTest {

    @Test
    void duplicateKeyThrows() throws Throwable {
        final Executable register = () -> VideoSettings.booleanOption("test", "test.duplicate").tooltip("test.duplicate.tooltip").binding(() -> false, value -> {}).register();
        register.execute();
        assertThrows(IllegalStateException.class, register);
    }
}
