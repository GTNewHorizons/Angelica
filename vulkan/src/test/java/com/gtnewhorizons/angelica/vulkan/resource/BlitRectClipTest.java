package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class BlitRectClipTest {

    private static final int ALL = 0x7FFF_FFFF;
    private static final FormatTable FULL = new FormatTable(_ -> ALL);
    private static final FormatTable NO_UNORM16 = new FormatTable(format -> format == VK10.VK_FORMAT_R16G16B16A16_UNORM ? 0 : ALL);
    private static final FormatTable NO_BLIT = new FormatTable(_ -> ALL & ~(VK10.VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT));
    private static final FormatTable NO_FILTER = new FormatTable(_ -> ALL & ~VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT);

    private record Size(int readWidth, int readHeight, int drawWidth, int drawHeight) {}

    private static final Size BIG = new Size(64, 64, 64, 64);

    private static int[] r(int... v) {
        return v;
    }

    private static void set(BlitRect rect, int[] src, int[] dst, Size size, int[] scissor) {
        rect.set(src[0], src[1], src[2], src[3], dst[0], dst[1], dst[2], dst[3], size.readWidth, size.readHeight, size.drawWidth, size.drawHeight,
            scissor != null, scissor == null ? 0 : scissor[0], scissor == null ? 0 : scissor[1], scissor == null ? 0 : scissor[2], scissor == null ? 0 : scissor[3]);
    }

    static Stream<Arguments> clips() {
        return Stream.of(
            arguments("destination before the near edge", r(0, 0, 16, 16), r(-4, 0, 12, 16), BIG, r(0, 0, 12, 16), new double[] {4, 0, 16, 16}, true),
            arguments("destination past the far edge", r(0, 0, 16, 16), r(0, 0, 16, 16), new Size(64, 64, 10, 64), r(0, 0, 10, 16), new double[] {0, 0, 10, 16}, true),
            arguments("mirrored source past the near edge", r(0, 12, 16, -4), r(0, 0, 16, 16), BIG, r(0, 0, 16, 12), new double[] {0, 12, 16, 0}, true),
            arguments("edge before the source image", r(-1, 0, 1, 1), r(0, 0, 5, 1), new Size(8, 8, 64, 64), r(2, 0, 5, 1), new double[] {-0.2, 0, 1, 1}, false),
            arguments("center on the far source edge is outside", r(0, 0, 4, 4), r(0, 0, 2, 2), new Size(3, 3, 64, 64), r(0, 0, 1, 1), new double[] {0, 0, 2, 2}, true),
            arguments("center on the near source edge is inside", r(3, 0, -1, 1), r(0, 0, 2, 1), BIG, r(0, 0, 2, 1), new double[] {3, 0, -1, 1}, false),
            arguments("source past both edges", r(-4, 0, 68, 16), r(0, 0, 72, 16), new Size(64, 64, 128, 64), r(4, 0, 68, 16), new double[] {0, 0, 64, 16}, true),
            arguments("rectangles far past every edge", r(-1 << 29, 0, 1 << 29, 16), r(-1 << 29, 0, 1 << 29, 16), BIG, r(0, 0, 64, 16), new double[] {0, 0, 64, 16}, true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clips")
    void clipsTheDestinationAndMovesTheSourceAtTheSameScale(String label, int[] src, int[] dst, Size size, int[] expected, double[] source, boolean exact) {
        final BlitRect rect = new BlitRect();
        set(rect, src, dst, size, null);
        assertFalse(rect.empty());
        assertArrayEquals(expected, new int[] {rect.dstX0, rect.dstY0, rect.dstX1, rect.dstY1});
        assertArrayEquals(source, new double[] {rect.srcX0, rect.srcY0, rect.srcX1, rect.srcY1}, 1e-12);
        assertEquals(exact, Reflect.<Boolean>get(rect, "exact"));
    }

    static Stream<Arguments> empties() {
        return Stream.of(
            arguments("destination outside", r(0, 0, 16, 16), r(64, 0, 80, 16), BIG, null),
            arguments("source outside", r(70, 0, 80, 16), r(0, 0, 10, 16), BIG, null),
            arguments("scissor outside the copy", r(0, 0, 16, 16), r(0, 0, 16, 16), BIG, r(32, 32, 8, 8)),
            arguments("scissor without width", r(0, 0, 16, 16), r(0, 0, 16, 16), BIG, r(0, 0, 0, 8)),
            arguments("source without width", r(0, 0, 0, 16), r(0, 0, 16, 16), BIG, null),
            arguments("destination without height", r(0, 0, 16, 16), r(0, 4, 16, 4), BIG, null),
            arguments("no draw area", r(0, 0, 16, 16), r(0, 0, 16, 16), new Size(64, 64, 0, 64), null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("empties")
    void writesNoPixel(String label, int[] src, int[] dst, Size size, int[] scissor) {
        final BlitRect rect = new BlitRect();
        set(rect, src, dst, size, scissor);
        assertTrue(rect.empty());
    }

    private static FormatInfo format(FormatTable table, int gl) {
        final int attachment = gl == GL30.GL_DEPTH_COMPONENT24 || gl == GL30.GL_DEPTH24_STENCIL8 ? VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT : VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
        return assertInstanceOf(FormatInfo.class, table.resolve(gl, attachment));
    }

    static Stream<Arguments> paths() {
        final int color = GL11.GL_COLOR_BUFFER_BIT;
        final int nearest = GL11.GL_NEAREST;
        final int linear = GL11.GL_LINEAR;
        final int rgba8 = GL11.GL_RGBA8;
        final int ui = GL30.GL_RGBA8UI;
        final int[] same = r(16, 16, 24, 24);
        final int[] scaled = r(16, 16, 32, 32);
        return Stream.of(
            arguments("integer, linear, nothing to write", FULL, ui, ui, r(80, 80, 88, 88), color, linear, Path.INVALID_OPERATION),
            arguments("source has no blit feature", NO_BLIT, rgba8, rgba8, scaled, color, nearest, Path.DRAW),
            arguments("unfilterable, linear", NO_FILTER, rgba8, rgba8, scaled, color, linear, Path.DRAW),
            arguments("float into normalized held as float", NO_UNORM16, GL30.GL_RGBA16F, GL11.GL_RGBA16, same, color, nearest, Path.DRAW),
            arguments("depth of depth-stencil into depth only", FULL, GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_COMPONENT24, same, GL11.GL_DEPTH_BUFFER_BIT, nearest, Path.DRAW));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paths")
    void picksTheCommandThatGivesGlsResult(String label, FormatTable table, int from, int to, int[] dst, int aspect, int filter, Path expected) {
        final BlitRect rect = new BlitRect();
        set(rect, r(0, 0, 8, 8), dst, BIG, null);
        assertEquals(expected, rect.path(format(table, from), format(table, to), aspect, filter, false, false));
    }
}
