package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletenessTest {

    private final FakeTextureSession fake = new FakeTextureSession();

    @AfterEach
    void close() {
        fake.close();
    }

    @Test
    void anUnsizedFormatIsAnotherOneThanItsSizedFormat() {
        final TextureObject t = fake.texture(GL11.GL_TEXTURE_2D);
        for (int level = 0; level < 3; level++) {
            fake.define(t, 0, level, 4 >> level, 4 >> level, 1, GL11.GL_RGBA8);
        }
        t.changed();
        assertTrue(t.complete(t.sampler));
        fake.define(t, 0, 1, 2, 2, 1, GL11.GL_RGBA);
        t.changed();
        assertFalse(t.complete(t.sampler));
    }

    private void assertUsable(int internalFormat, int mode, Sampled... usable) {
        final TextureObject t = fake.texture(GL11.GL_TEXTURE_2D);
        fake.define(t, 0, 0, 8, 8, 1, internalFormat);
        t.sampler.minFilter = t.sampler.magFilter = GL11.GL_NEAREST;
        t.depthStencilMode = mode;
        final int kinds = Completeness.usableKinds(t, t.sampler);
        for (Sampled sampled : Sampled.values()) {
            assertEquals(Arrays.asList(usable).contains(sampled), (kinds & Completeness.bit(sampled)) != 0, sampled.name());
        }
    }

    @Test
    void onlyTheKindTheShaderSamplesIsUsed() {
        assertUsable(GL11.GL_RGBA8, GL11.GL_DEPTH_COMPONENT, Sampled.FLOAT);
        assertUsable(GL30.GL_RGBA8I, GL11.GL_DEPTH_COMPONENT, Sampled.INT);
        assertUsable(GL30.GL_RGBA8UI, GL11.GL_DEPTH_COMPONENT, Sampled.UINT);
        assertUsable(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, Sampled.FLOAT, Sampled.SHADOW);
        assertUsable(GL30.GL_DEPTH24_STENCIL8, GL11.GL_STENCIL_INDEX, Sampled.UINT);
    }
}
