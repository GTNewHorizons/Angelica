package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.shader.TestStages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PipelineLibrariesTest {

    private final FakeDriver fake = new FakeDriver();
    private final PipelineLayout layout = new DescriptorLayoutCache(fake.device()).acquire(new LayoutSpec(SetSpec.EMPTY, SetSpec.EMPTY));
    private final LinkedBlockingQueue<Destroyable> retired = new LinkedBlockingQueue<>();
    private final PipelineCache cache = new PipelineCache(fake.device(), TestCaps.without(), retired::add);

    @AfterEach
    void close() {
        cache.destroy();
    }

    private Pipeline get(PipelineState s) {
        return cache.get(PipelineFixtures.key(s), s);
    }

    @Test
    void theOptimizedLinkReplacesTheFastOne() throws Exception {
        fake.take();
        final PipelineState s = PipelineFixtures.state(TestStages.linked(layout, 11L, 14L));
        final Pipeline pipeline = get(s);
        final List<Long> built = fake.awaitCalls(6).stream().map(call -> Long.parseLong(call.split(" ")[1])).toList();
        final Destroyable fast = retired.poll(10L, TimeUnit.SECONDS);
        assertNotNull(fast, "the fast link is not retired");
        assertEquals(built.get(5), pipeline.handle());
        fast.destroy();
        assertEquals(List.of("DestroyPipeline " + built.get(4)), fake.take());

        s.formats = PipelineFixtures.colorFormats(1);
        get(s);
        assertEquals(3, fake.awaitCalls(3).size(), "one library and two links");
        assertNotNull(retired.poll(10L, TimeUnit.SECONDS));
        assertEquals(List.of(), fake.take());
    }

    @Test
    void aProgramWithoutAFragmentShaderIsBuiltWhole() throws Exception {
        fake.take();
        get(PipelineFixtures.state(TestStages.linked(layout, 11L, 0L)));
        PipelineFixtures.drain(cache);
        assertEquals(1, fake.take().size());
    }
}
