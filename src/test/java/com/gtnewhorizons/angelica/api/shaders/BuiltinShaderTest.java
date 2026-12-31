package com.gtnewhorizons.angelica.api.shaders;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class BuiltinShaderTest {
    @Test
    void terrainUsesDifferentNamespacesForEachStage() {
        final var previous = BuiltinShader.TERRAIN.setExtension(new BuiltinShader.Extension() {
            @Override public String vertex(String source) { return "vertex"; }
            @Override public String fragment(String source) { return "fragment"; }
        });
        try {
            assertEquals("vertex", BuiltinShader.transform("sodium:blocks/block_layer_opaque.vsh", "raw"));
            assertEquals("fragment", BuiltinShader.transform("angelica:blocks/block_layer_opaque.fsh", "raw"));
            assertSame("raw", BuiltinShader.transform("sodium:blocks/block_layer_opaque.fsh", "raw"));
            assertSame("raw", BuiltinShader.transform("angelica:cloud.frag", "raw"));
        } finally {
            BuiltinShader.TERRAIN.setExtension(previous);
        }
    }
}
