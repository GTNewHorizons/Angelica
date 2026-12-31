package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TexelWriterTest {

    @Test
    void anEmulatedNormalizedFormatClamps() {
        final FormatInfo to = new FormatTable(format -> format == VK10.VK_FORMAT_R8G8B8A8_SNORM ? 0 : -1).resolve(GL31.GL_RGBA8_SNORM);
        assertEquals(VK10.VK_FORMAT_R16G16B16A16_SFLOAT, to.vkFormat());
        final TexelWriter writer = new TexelWriter();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final FloatBuffer in = stack.floats(2.0f, -3.0f, 0.5f, 0.0f, 0.0f, 0.5f, -3.0f, 2.0f);
            final short[] halves = new short[8];
            final ShortBuffer out = stack.mallocShort(8);
            writer.begin(to, GL11.GL_RGBA, GL11.GL_FLOAT, false);
            writer.write(MemoryUtil.memAddress(in), 32, 2, 1, MemoryUtil.memAddress(out), 0L);
            out.get(halves);
            assertArrayEquals(new short[] {0x3C00, (short) 0xBC00, 0x3800, 0, 0, 0x3800, (short) 0xBC00, 0x3C00}, halves);
        } finally {
            writer.destroy();
        }
    }
}
