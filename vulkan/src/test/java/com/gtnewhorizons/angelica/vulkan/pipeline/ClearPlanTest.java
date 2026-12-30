package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.attachment;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.format;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.targets;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ClearPlanTest {

    private static final Attachment COLOR = attachment(new TrackedImage(1L, VK10.VK_IMAGE_ASPECT_COLOR_BIT, "color"), null, 1L, VK10.VK_FORMAT_R8G8B8A8_UNORM);
    private static final Attachment DEPTH_STENCIL = attachment(new TrackedImage(2L, VK10.VK_IMAGE_ASPECT_DEPTH_BIT | VK10.VK_IMAGE_ASPECT_STENCIL_BIT, "depth"), null, 2L, VK10.VK_FORMAT_D32_SFLOAT_S8_UINT);

    private final ClearPlan plan = new ClearPlan();

    private void begin() {
        plan.begin(targets(DEPTH_STENCIL, DEPTH_STENCIL, COLOR, COLOR));
    }

    @ParameterizedTest
    @CsvSource({GL11.GL_RGBA8 + ", 15, 1, 0", GL11.GL_RGBA8 + ", 7, 0, 1", GL11.GL_RGB8 + ", 7, 1, 0", GL11.GL_LUMINANCE8 + ", 1, 1, 0", GL11.GL_LUMINANCE8 + ", 14, 0, 0", GL11.GL_ALPHA8 + ", 8, 1, 0", GL11.GL_ALPHA8 + ", 7, 0, 0", GL11.GL_LUMINANCE8_ALPHA8 + ", 9, 1, 0",
        GL11.GL_LUMINANCE8_ALPHA8 + ", 1, 0, 1"})
    void aMaskIsPartialOnlyOverComponentsTheFormatHas(int gl, int writeMask, int clears, int masked) {
        begin();
        plan.color(0, format(gl), 1f, 1f, 1f, 1f, writeMask);
        assertArrayEquals(new int[] {clears, masked}, new int[] {plan.clears(), plan.colorsToDraw()});
    }

    @ParameterizedTest
    @CsvSource({"0xFF, false", "-1, false", "0x0F, true"})
    void onlyAPartialStencilMaskNeedsADraw(int writeMask, boolean draws) {
        begin();
        plan.stencil(1, writeMask);
        assertEquals(draws ? 0 : ClearPlan.STENCIL, plan.clears());
        assertEquals(draws, plan.needsDraw());
    }

    @Test
    void targetsWithALargerAttachmentAreNotFoldable() {
        plan.begin(new RenderTargets(new Attachment[] {COLOR}, null, null, 64, 32, false));
        assertFalse(plan.foldable());
    }
}
