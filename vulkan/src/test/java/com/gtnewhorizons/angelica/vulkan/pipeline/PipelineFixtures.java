package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Rank;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.lwjgl.vulkan.VK10;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;

public final class PipelineFixtures {

    private static final FormatTable EVERY_FEATURE = new FormatTable(_ -> Integer.MAX_VALUE);

    private PipelineFixtures() {}

    public static void drain(PipelineCache cache) throws InterruptedException {
        final int workers = Reflect.<ThreadPoolExecutor>get(cache, "shaderBuilds").getCorePoolSize();
        final CountDownLatch idle = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            cache.submit(Rank.SAVE, () -> {
                idle.countDown();
                try {
                    idle.await();
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        idle.await();
    }

    static final ScopeListener NOBODY = new ScopeListener() {
        @Override
        public void scopeBegun() {}
        @Override
        public void scopeEnding() {}
        @Override
        public void clearPassRecorded() {}
        @Override
        public void scopeEnded() {}
    };

    static VkCaps withoutLibraries() {
        return TestCaps.without(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY);
    }

    static PipelineState state(ProgramStages stages) {
        final PipelineState s = new PipelineState();
        s.stages = stages;
        s.formats = colorFormats(2);
        return s;
    }

    static PipelineState blending(ProgramStages stages) {
        final PipelineState s = state(stages);
        s.topologyClass = Topology.CLASS_LINE;
        s.formats = colorFormats(PipelineState.MAX_SLOTS);
        final int factor = VK10.VK_BLEND_FACTOR_SRC1_ALPHA;
        Arrays.fill(s.blend, PipelineState.blend(factor, factor, VK10.VK_BLEND_OP_SUBTRACT, factor, factor, VK10.VK_BLEND_OP_MIN));
        s.logicOpEnable = true;
        return s;
    }

    static Formats colorFormats(int count) {
        final int[] colors = new int[count];
        for (int i = 0; i < count; i++) {
            colors[i] = VK10.VK_FORMAT_R8G8B8A8_UNORM;
        }
        return Formats.of(colors, VK10.VK_FORMAT_D32_SFLOAT, VK10.VK_FORMAT_UNDEFINED);
    }

    static PipelineKey key(PipelineState s) {
        return new PipelineKey().encode(s);
    }

    static FormatInfo format(int gl) {
        return EVERY_FEATURE.resolve(gl);
    }

    static Attachment attachment(TrackedImage image, TrackedVersion version, long view, int format) {
        return new Attachment(image, version, image.whole(), 0, view, format);
    }

    static RenderTargets targets(Attachment depth, Attachment stencil, Attachment... colors) {
        return new RenderTargets(colors, depth, stencil, 64, 32, true);
    }
}
