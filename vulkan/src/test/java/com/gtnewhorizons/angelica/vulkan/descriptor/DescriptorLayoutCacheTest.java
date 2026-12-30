package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.frame.FrameAccess;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.FakeTimeline;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.vulkan.descriptor.FakeDescriptors.dynamicBlocks;
import static com.gtnewhorizons.angelica.vulkan.descriptor.FakeDescriptors.samplers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DescriptorLayoutCacheTest {

    private final FakeDriver driver = new FakeDriver();
    private final DescriptorLayoutCache cache = new DescriptorLayoutCache(driver.device());
    private final DeferredDestroyQueue queue = new DeferredDestroyQueue();
    private final FakeTimeline gpu = new FakeTimeline();
    private final DescriptorLayoutCache.Retirer retirer = (version, destroyable) -> VersionUses.retire(version, queue, destroyable);

    private Set<Long> pipelineLayouts() {
        return driver.live("PipelineLayout");
    }

    private Set<Long> setLayouts() {
        return driver.live("DescriptorSetLayout");
    }

    @Test
    void theLastReleaseWaitsForTheDeferredQueue() {
        final PipelineLayout a = cache.acquire(new LayoutSpec(samplers(1), SetSpec.EMPTY));
        cache.acquire(a.spec());
        cache.release(a, retirer);
        queue.drain(gpu);
        assertEquals(1, pipelineLayouts().size(), "one holder is left");
        cache.release(a, retirer);
        assertEquals(1, pipelineLayouts().size());
        queue.drain(gpu);
        assertTrue(pipelineLayouts().isEmpty() && setLayouts().isEmpty());
    }

    @Test
    void aLayoutMarkedByAnOpenRecordingLivesUntilItsSubmitCompletes() {
        final RecordingEpochs epochs = new RecordingEpochs();
        final PipelineLayout a = cache.acquire(new LayoutSpec(samplers(1), SetSpec.EMPTY));
        assertTrue(FrameAccess.uses(epochs).read(a));
        cache.release(a, retirer);
        gpu.completed = 3;
        queue.drain(gpu);
        epochs.submitted(4L);
        queue.drain(gpu);
        assertEquals(1, pipelineLayouts().size());
        gpu.completed = 4;
        queue.drain(gpu);
        assertTrue(pipelineLayouts().isEmpty());
    }

    @Test
    void aSetLayoutOutlivesEveryPipelineLayoutThatUsesIt() {
        final PipelineLayout a = cache.acquire(new LayoutSpec(samplers(1), dynamicBlocks(1)));
        final PipelineLayout b = cache.acquire(new LayoutSpec(samplers(1), dynamicBlocks(2)));
        cache.release(a, retirer);
        queue.drain(gpu);
        assertEquals(Set.of(b.set0().handle(), b.set1().handle(), b.set2().handle()), setLayouts());
    }

    @Test
    void aReleasedSpecGetsANewLayoutWhileTheOldOneRetires() {
        final PipelineLayout a = cache.acquire(new LayoutSpec(samplers(1), SetSpec.EMPTY));
        cache.release(a, retirer);
        assertNotSame(a, cache.acquire(a.spec()));
        queue.drain(gpu);
        assertEquals(1, pipelineLayouts().size());
        assertEquals(2, setLayouts().size());
    }

    @Test
    void destroyAllTakesRetiringLayoutsAndTheirLaterDestroyDoesNothing() {
        cache.release(cache.acquire(new LayoutSpec(samplers(1), SetSpec.EMPTY)), retirer);
        cache.acquire(new LayoutSpec(samplers(2), SetSpec.EMPTY));
        cache.destroyAll();
        assertTrue(pipelineLayouts().isEmpty() && setLayouts().isEmpty());
        driver.take();
        queue.drainAll();
        assertEquals(List.of(), driver.take());
    }

    @Test
    void aVariantSharesTheFirstTwoSetLayouts() {
        final PipelineLayout plain = cache.acquire(new LayoutSpec(samplers(1), dynamicBlocks(1)));
        final PipelineLayout variant = cache.acquire(new LayoutSpec(samplers(1), dynamicBlocks(1), samplers(2)));
        assertSame(plain.set0(), variant.set0());
        assertSame(plain.set1(), variant.set1());
        cache.release(variant, retirer);
        queue.drain(gpu);
        assertEquals(Set.of(plain.set0().handle(), plain.set1().handle(), plain.set2().handle()), setLayouts());
    }

    @Test
    void aFailedPipelineLayoutLeavesNoSetLayoutBehind() {
        driver.fail("CreatePipelineLayout", VK10.VK_ERROR_OUT_OF_HOST_MEMORY);
        assertThrows(VulkanException.class, () -> cache.acquire(new LayoutSpec(samplers(1), dynamicBlocks(1))));
        assertTrue(setLayouts().isEmpty());
    }
}
