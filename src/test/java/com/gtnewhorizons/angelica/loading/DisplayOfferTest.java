package com.gtnewhorizons.angelica.loading;

import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class DisplayOfferTest {

    private final List<String> calls = new ArrayList<>();
    private final Object format = new Object();

    private boolean offer(String name, String next, boolean ready, boolean creates) {
        final Logger log = mock(Logger.class, call -> {
            calls.add(call.getMethod().getName() + "[" + name + "] " + call.getArguments()[0]);
            return null;
        });
        return DisplayBackends.offer(log, name, next,
            () -> {
                calls.add(name + ".ready");
                return ready;
            },
            pixelFormat -> {
                assertSame(format, pixelFormat);
                calls.add(name + ".create");
                return creates;
            },
            () -> calls.add(name + ".fallBack"),
            () -> {
                calls.add("format");
                return format;
            });
    }

    private void assertCalls(String... expected) {
        assertEquals(Arrays.asList(expected), calls);
    }

    @Test
    void aBackendThatTakesTheWindowSaysSo() {
        assertTrue(offer("Vulkan", "SDL GPU", true, true));
        assertCalls("Vulkan.ready", "format", "Vulkan.create", "info[Vulkan] Created Vulkan window");
    }

    @Test
    void aFailedWindowFallsBack() {
        assertFalse(offer("Vulkan", "SDL GPU", true, false));
        assertCalls("Vulkan.ready", "format", "Vulkan.create", "warn[Vulkan] Vulkan could not take the window; falling back to SDL GPU", "Vulkan.fallBack");
    }

    @Test
    void aBackendRefusedByItsGateMakesNoWindow() {
        assertFalse(offer("SDL GPU", "OpenGL", false, true));
        assertCalls("SDL GPU.ready", "warn[SDL GPU] No usable SDL GPU device; creating an OpenGL window instead");
    }
}
