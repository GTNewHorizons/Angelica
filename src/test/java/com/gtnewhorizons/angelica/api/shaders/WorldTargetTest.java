package com.gtnewhorizons.angelica.api.shaders;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldTargetTest {
    @Test
    void requiresBothBindingsAndMatchingDimensions() {
        final var target = new WorldTarget(1, 2, 800, 600);
        assertTrue(target.matches(1, 2, 800, 600));
        assertFalse(target.matches(3, 2, 800, 600));
        assertFalse(target.matches(1, 3, 800, 600));
        assertFalse(target.matches(1, 2, 640, 600));
        assertFalse(target.matches(1, 2, 800, 480));
    }
}
