package com.gtnewhorizons.angelica.rendering.celeritas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeferredBlocksTest {

    @Test
    void packsWorldPositionPassesAndExtendedMetadata() {
        final DeferredBlocks blocks = new DeferredBlocks();
        blocks.add(-1, 255, -16, null, 0xFFFF, 0b10, null);
        blocks.add(35, 18, 49, null, 0, 0b01, null);

        assertEquals(15, blocks.x(0));
        assertEquals(15, blocks.y(0));
        assertEquals(0, blocks.z(0));
        assertEquals(0xFFFF, blocks.meta(0));
        assertFalse(blocks.hasPass(0, 0));
        assertTrue(blocks.hasPass(0, 1));

        assertEquals(3, blocks.x(1));
        assertEquals(2, blocks.y(1));
        assertEquals(1, blocks.z(1));
        assertEquals(0, blocks.meta(1));
        assertTrue(blocks.hasPass(1, 0));
        assertFalse(blocks.hasPass(1, 1));
    }
}
