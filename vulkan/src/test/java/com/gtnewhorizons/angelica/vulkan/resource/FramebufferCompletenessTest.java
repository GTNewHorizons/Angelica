package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Extent;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Point;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FramebufferCompletenessTest {

    private static final FormatTable FORMATS = new FormatTable(_ -> 0x7FFF_FFFF);

    private final Point depth = new Point();
    private final Point stencil = new Point();
    private final Point[] colors = {new Point(), new Point(), new Point()};
    private final Extent extent = new Extent();

    private static Point attach(Point p, int glFormat) {
        p.attached = p.defined = true;
        p.width = p.height = 64;
        p.layers = 1;
        p.format = FORMATS.resolve(glFormat);
        p.usage = p.format.isColor() ? VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT : VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        return p;
    }

    private Point color(int index) {
        return attach(colors[index], GL11.GL_RGBA8);
    }

    private static Arguments row(String name, Status expected, Consumer<FramebufferCompletenessTest> attach) {
        return arguments(name, expected, attach);
    }

    static Stream<Arguments> scenes() {
        return Stream.of(
            row("alpha", Status.INCOMPLETE_ATTACHMENT, t -> attach(t.colors[0], GL11.GL_ALPHA8)),
            row("luminance", Status.INCOMPLETE_ATTACHMENT, t -> attach(t.colors[0], GL11.GL_LUMINANCE8)),
            row("luminance and alpha", Status.INCOMPLETE_ATTACHMENT, t -> attach(t.colors[0], GL11.GL_LUMINANCE8_ALPHA8)),
            row("intensity", Status.INCOMPLETE_ATTACHMENT, t -> attach(t.colors[0], GL11.GL_INTENSITY8)),
            row("a format that cannot be rendered to", Status.UNSUPPORTED_FORMAT, t -> t.color(0).usage = VK10.VK_IMAGE_USAGE_SAMPLED_BIT),
            row("no image before that", Status.INCOMPLETE_ATTACHMENT, t -> {
                t.color(0).usage = VK10.VK_IMAGE_USAGE_SAMPLED_BIT;
                t.color(1).defined = false;
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenes")
    void theFirstFailedCheckIsReported(String name, Status expected, Consumer<FramebufferCompletenessTest> attach) {
        attach.accept(this);
        assertEquals(expected, FramebufferCompleteness.evaluate(depth, stencil, true, colors, extent));
    }

    @Test
    void theExtentIsWhatAllAttachmentsHave() {
        color(0).height = 32;
        color(1).width = 16;
        assertEquals(Status.COMPLETE, FramebufferCompleteness.evaluate(depth, stencil, true, colors, extent));
        assertArrayEquals(new int[] {16, 32}, new int[] {extent.width, extent.height});
    }
}
