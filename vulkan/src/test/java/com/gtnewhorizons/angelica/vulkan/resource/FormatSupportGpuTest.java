package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.vulkan.VK10;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("vk-rig")
class FormatSupportGpuTest {

    private static final int FILTER = VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
    private static final int ATTACHMENT = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
    private static final int BLEND = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT;
    private static final int DEPTH_STENCIL = VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT;

    private static final int[] RENDERABLE_FILTERABLE = {
        GL30.GL_RGBA32F, GL11.GL_RGBA16, GL30.GL_RGBA16F, GL11.GL_RGBA8, GL21.GL_SRGB8_ALPHA8, GL11.GL_RGB10_A2, GL30.GL_R11F_G11F_B10F,
        GL30.GL_RG32F, GL30.GL_RG16, GL30.GL_RG16F, GL30.GL_RG8, GL30.GL_R32F, GL30.GL_R16F, GL30.GL_R16, GL30.GL_R8};

    private static final int[] RENDERABLE_INTEGER = {
        GL30.GL_RGBA32I, GL30.GL_RGBA32UI, GL30.GL_RGBA16I, GL30.GL_RGBA16UI, GL30.GL_RGBA8I, GL30.GL_RGBA8UI, GL33.GL_RGB10_A2UI,
        GL30.GL_RG32I, GL30.GL_RG32UI, GL30.GL_RG16I, GL30.GL_RG16UI, GL30.GL_RG8I, GL30.GL_RG8UI,
        GL30.GL_R32I, GL30.GL_R32UI, GL30.GL_R16I, GL30.GL_R16UI, GL30.GL_R8I, GL30.GL_R8UI};

    private static final int[] SAMPLED_FILTERABLE = {
        GL31.GL_RGBA16_SNORM, GL31.GL_RGBA8_SNORM, GL30.GL_RGB32F, GL31.GL_RGB16_SNORM, GL30.GL_RGB16F, GL11.GL_RGB16, GL31.GL_RGB8_SNORM,
        GL11.GL_RGB8, GL21.GL_SRGB8, GL30.GL_RGB9_E5, GL31.GL_RG16_SNORM, GL31.GL_RG8_SNORM, GL31.GL_R16_SNORM, GL31.GL_R8_SNORM};

    private static final int[] SAMPLED_INTEGER = {
        GL30.GL_RGB32I, GL30.GL_RGB32UI, GL30.GL_RGB16I, GL30.GL_RGB16UI, GL30.GL_RGB8I, GL30.GL_RGB8UI};

    private static final int[] DEPTH = {
        GL30.GL_DEPTH_COMPONENT32F, GL14.GL_DEPTH_COMPONENT24, GL14.GL_DEPTH_COMPONENT16, GL30.GL_DEPTH32F_STENCIL8, GL30.GL_DEPTH24_STENCIL8};

    private static final int[] LEGACY = {
        GL11.GL_ALPHA8, GL11.GL_ALPHA16, GL11.GL_LUMINANCE8, GL11.GL_LUMINANCE16, GL11.GL_LUMINANCE8_ALPHA8, GL11.GL_LUMINANCE16_ALPHA16,
        GL11.GL_INTENSITY8, GL11.GL_INTENSITY16};

    private static final int[] STENCIL = {GL30.GL_STENCIL_INDEX8};

    @RegisterExtension
    final VkRig rig = new VkRig();

    private final List<String> unsupported = new ArrayList<>();

    @Test
    void everyRequiredFormatHasStorageForItsRequiredUses() {
        final FormatTable table = FormatTable.of(rig.physicalDevice());
        require(table, RENDERABLE_FILTERABLE, FILTER | ATTACHMENT | BLEND);
        require(table, RENDERABLE_INTEGER, ATTACHMENT);
        require(table, SAMPLED_FILTERABLE, FILTER);
        require(table, SAMPLED_INTEGER, 0);
        require(table, DEPTH, DEPTH_STENCIL);
        require(table, STENCIL, DEPTH_STENCIL);
        require(table, LEGACY, 0);
        require(table, LEGACY, ATTACHMENT);
        assertEquals(List.of(), unsupported);
    }

    private void require(FormatTable table, int[] formats, int features) {
        for (int gl : formats) {
            if (table.resolve(gl, features) == null) unsupported.add("0x" + Integer.toHexString(gl));
        }
    }
}
