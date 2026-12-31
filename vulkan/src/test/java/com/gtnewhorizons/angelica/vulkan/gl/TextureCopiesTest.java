package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL41;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextureCopiesTest {

    static Stream<Arguments> viewClasses() {
        return Stream.of(
            Arguments.of(GL11.GL_RGBA8, GL30.GL_R32UI, true),
            Arguments.of(GL11.GL_RGBA8, GL30.GL_RGB9_E5, true),
            Arguments.of(GL11.GL_RGB8, GL21.GL_SRGB8, true),
            Arguments.of(GL30.GL_RGB16F, GL30.GL_RGBA8UI, false),
            Arguments.of(GL30.GL_RGB16F, GL11.GL_RGB16, true),
            Arguments.of(GL30.GL_RGB32F, GL30.GL_RGB32UI, true),
            Arguments.of(GL11.GL_RGBA8, GL30.GL_RG8, false),
            Arguments.of(GL41.GL_RGB565, GL30.GL_RG8, false),
            Arguments.of(GL41.GL_RGB565, GL41.GL_RGB565, true),
            Arguments.of(GL14.GL_DEPTH_COMPONENT16, GL14.GL_DEPTH_COMPONENT24, false));
    }

    @ParameterizedTest
    @MethodSource("viewClasses")
    void viewClassesFollowTheGlTable(int from, int to, boolean compatible) {
        assertEquals(compatible, TextureCopies.compatible(from, to));
        assertEquals(compatible, TextureCopies.compatible(to, from));
    }

    private static boolean sameTexels(FormatTable table, int from, int to) {
        return TextureCopies.sameTexels(table.resolve(from), from, table.resolve(to), to);
    }

    @Test
    void equalStorageOfOtherTexelsIsNotTheSameTexels() {
        final FormatTable full = new FormatTable(_ -> Integer.MAX_VALUE);
        final FormatTable without16 = new FormatTable(format -> format == VK10.VK_FORMAT_R16_UNORM || format == VK10.VK_FORMAT_R16_SNORM ? 0 : Integer.MAX_VALUE);
        assertEquals(true, sameTexels(full, GL11.GL_RGBA8, GL30.GL_R32UI));
        assertEquals(true, sameTexels(full, GL11.GL_RGB8, GL21.GL_SRGB8));
        assertEquals(true, sameTexels(without16, GL30.GL_R16, GL30.GL_R16));
        assertEquals(false, sameTexels(without16, GL30.GL_R16, GL31.GL_R16_SNORM));
    }

    @Test
    void depthTakesD32WhenD24CannotBeCopiedTo() {
        final FormatTable formats = new FormatTable(format -> format == VK10.VK_FORMAT_D24_UNORM_S8_UINT ? ~VK11.VK_FORMAT_FEATURE_TRANSFER_DST_BIT : ~0);
        assertEquals(VK10.VK_FORMAT_D32_SFLOAT_S8_UINT, Fbo0Target.format(formats, GL30.GL_DEPTH24_STENCIL8, VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT).vkFormat());
    }

    static Stream<Arguments> depths() {
        return Stream.of(
            Arguments.of(VK10.VK_FORMAT_D16_UNORM, 0xAAAAFFFF, 1.0f),
            Arguments.of(VK10.VK_FORMAT_X8_D24_UNORM_PACK32, 0xAAFFFFFF, 1.0f),
            Arguments.of(VK10.VK_FORMAT_D24_UNORM_S8_UINT, 0xAAFFFFFF, 1.0f),
            Arguments.of(VK10.VK_FORMAT_D32_SFLOAT, Float.floatToRawIntBits(0.25f), 0.25f),
            Arguments.of(VK10.VK_FORMAT_D32_SFLOAT_S8_UINT, Float.floatToRawIntBits(0.25f), 0.25f));
    }

    @ParameterizedTest
    @MethodSource("depths")
    void storedDepthsBecomeFloats(int vkFormat, int stored, float expected) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long texel = stack.nmalloc(4, 4);
            final long out = stack.nmalloc(4, 4);
            MemoryUtil.memPutInt(texel, stored);
            TextureReadback.toFloats(vkFormat, texel, 1, out);
            assertEquals(expected, MemoryUtil.memGetFloat(out));
        }
    }
}
