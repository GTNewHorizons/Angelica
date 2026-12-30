package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL42;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.attachment;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.targets;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderingScopeTest {

    private final FakeDriver fake = new FakeDriver();
    private final TrackedImage image = new TrackedImage(1L, VK10.VK_IMAGE_ASPECT_COLOR_BIT, "color");
    private final RenderTargets targets = targets(null, null, attachment(image, null, 11L, VK10.VK_FORMAT_R8G8B8A8_UNORM));

    @ParameterizedTest(name = "stored {0}, barrier 0x{1}")
    @CsvSource({"true, " + GL42.GL_FRAMEBUFFER_BARRIER_BIT + ", false", "true, " + GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT + ", true", "true, 0, true",
        "false, " + GL42.GL_FRAMEBUFFER_BARRIER_BIT + ", true"})
    void aFramebufferBarrierAfterAStoreToAnAttachmentNeedsANewScope(boolean stores, int barriers, boolean kept) {
        final RenderingScope scope = new RenderingScope(fake.commands(), fake.uses(), PipelineFixtures.NOBODY);
        fake.commands().require(image, ImageUse.storage(VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, true, stores, false));
        scope.ensureOpen(targets, RenderingScope.COLOR_FEEDBACK);
        fake.commands().imageUsed(fake.commands().layout(image), image.whole(), stores, scope.generation());
        fake.commands().storage().explicitBarrier(barriers, scope.generation());
        assertEquals(kept, scope.accepts(targets, RenderingScope.COLOR_FEEDBACK));
    }
}
