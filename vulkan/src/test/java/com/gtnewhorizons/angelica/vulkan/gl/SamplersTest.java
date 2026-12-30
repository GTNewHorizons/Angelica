package com.gtnewhorizons.angelica.vulkan.gl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplersTest {

    private final FakeTextureSession fake = new FakeTextureSession();

    @AfterEach
    void close() {
        fake.close();
    }

    @Test
    void aStampMovesOnlyOnAChangeAndNeverComesBack() {
        final int sampler = fake.samplers.genSamplers();
        final int stamp = fake.samplers.stamp(sampler);
        fake.samplers.samplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        assertEquals(stamp, fake.samplers.stamp(sampler));
        fake.samplers.samplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        final int moved = fake.samplers.stamp(sampler);
        assertNotEquals(stamp, moved);
        fake.samplers.deleteSamplers(sampler);
        final int reused = fake.samplers.stamp(fake.samplers.genSamplers());
        assertTrue(reused != stamp && reused != moved);
    }
}
