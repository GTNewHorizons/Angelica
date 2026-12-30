package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SamplerCacheTest {

    private final SamplerMapping mapping = new SamplerMapping(SamplerMappingTest.FULL);
    private final FormatInfo format = new FormatTable(_ -> 0x7FFF_FFFF).resolve(GL11.GL_RGBA8);
    private final FakeDriver driver = new FakeDriver();
    private final SamplerCache cache = new SamplerCache(driver.device(), 2);

    private void map(SamplerState state, SamplerMapping.Desc desc) {
        mapping.map(state, false, false, GL11.GL_TEXTURE_2D, format, VK10.VK_IMAGE_ASPECT_COLOR_BIT, Swizzle.IDENTITY, desc);
    }

    private int live() {
        return driver.live("Sampler").size();
    }

    private long sampler(SamplerState state) {
        final SamplerMapping.Desc desc = new SamplerMapping.Desc();
        map(state, desc);
        return cache.get(desc);
    }

    private long plain(float maxLod) {
        final SamplerState state = new SamplerState();
        state.maxLod = maxLod;
        return sampler(state);
    }

    @Test
    void whatIsAboveTheLimitThrowsAndTakesNothingAway() {
        final long first = plain(1);
        plain(2);
        assertThrows(IllegalStateException.class, () -> plain(3));
        assertEquals(first, plain(1));
        assertEquals(2, live());
        cache.destroy();
        assertEquals(0, live());
    }

    @Test
    void aFailedCreationTakesNoRoom() {
        plain(1);
        driver.fail("CreateSampler", VK10.VK_ERROR_OUT_OF_HOST_MEMORY);
        assertEquals(VK10.VK_ERROR_OUT_OF_HOST_MEMORY, assertThrows(VulkanException.class, () -> plain(2)).result());
        driver.fail("CreateSampler", VK10.VK_SUCCESS);
        plain(2);
        assertEquals(2, live());
    }

    @Test
    void threadsShareOneSamplerPerState() throws InterruptedException {
        final SamplerCache shared = new SamplerCache(driver.device(), 64);
        final TestThreads.Body body = () -> {
            final SamplerMapping.Desc own = new SamplerMapping.Desc();
            final SamplerState state = new SamplerState();
            for (int i = 0; i < 2000; i++) {
                state.maxLod = i % 16;
                map(state, own);
                shared.get(own);
            }
        };
        final TestThreads.Worker first = TestThreads.start("sampler 1", body);
        TestThreads.run("sampler 2", body);
        first.join();
        assertEquals(16, live());
    }
}
