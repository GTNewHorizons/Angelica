package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect.Path;
import com.gtnewhorizons.angelica.vulkan.resource.FakeImages;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ImageBlitsTest {

    private static final int SIZE = 16;
    private static final int T1D = GL11.GL_TEXTURE_1D;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int T3D = GL12.GL_TEXTURE_3D;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
    private static final int STENCIL = VK10.VK_IMAGE_ASPECT_STENCIL_BIT;

    private final FakeImages images = new FakeImages();

    private Surface surface(int target, int internalFormat, int level, int layer) {
        final ImageVersion image = (ImageVersion) images.allocator.create("surface", target, images.formats.resolve(internalFormat), SIZE, target == T1D ? 1 : SIZE, target == T3D || target == ARRAY ? 4 : 1, 3);
        return new Surface(image, level, layer, image.format().vkFormat());
    }

    private Surface flat(int internalFormat) {
        return surface(T2D, internalFormat, 0, 0);
    }

    private static BlitRect rect(Surface from, Surface to, boolean whole) {
        final BlitRect rect = new BlitRect();
        final int height = Math.min(from.height, to.height);
        rect.set(0, 0, 4, Math.min(height, 4), 0, 0, whole ? 4 : 8, Math.min(height, whole ? 4 : 8), from.width, from.height, to.width, to.height, false, 0, 0, 0, 0);
        assertFalse(rect.empty());
        return rect;
    }

    private static Path path(Surface from, Surface to, boolean whole, int buffers, boolean srgb) {
        return ImageBlits.path(from, to, rect(from, to, whole), buffers, false, srgb, from.width, from.height);
    }

    static Stream<Arguments> drawn() {
        return Stream.of(
            arguments("into another level of a volume", new int[] {T3D, 0, 2}, new int[] {T3D, 1, 1}, false),
            arguments("a slice stretched into a layer", new int[] {T3D, 0, 2}, new int[] {ARRAY, 0, 3}, false),
            arguments("a layer stretched into a slice", new int[] {ARRAY, 0, 3}, new int[] {T3D, 0, 2}, false),
            arguments("a line into a plane", new int[] {T1D, 0, 0}, new int[] {T2D, 0, 0}, true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("drawn")
    void whatACommandGetsWrongIsDrawn(String name, int[] from, int[] to, boolean whole) {
        assertEquals(Path.DRAW, path(surface(from[0], GL11.GL_RGBA8, from[1], from[2]), surface(to[0], GL11.GL_RGBA8, to[1], to[2]), whole, COLOR, false));
    }

    @Test
    void oneAspectOfTwoIsDrawn() {
        final Surface from = flat(GL30.GL_DEPTH24_STENCIL8);
        final Surface to = flat(GL30.GL_DEPTH24_STENCIL8);
        assertEquals(Path.DRAW, path(from, to, true, GL11.GL_DEPTH_BUFFER_BIT, false));
        assertEquals(Path.DRAW, path(from, to, true, GL11.GL_STENCIL_BUFFER_BIT, false));
    }

    @Test
    void encodedColorsAreConvertedByACommandOnlyWhenEnabled() {
        final Surface from = flat(GL21.GL_SRGB8_ALPHA8);
        final Surface to = flat(GL11.GL_RGBA8);
        assertEquals(Path.BLIT, path(from, to, true, COLOR, true));
        assertEquals(Path.DRAW, path(from, to, false, COLOR, false));
    }

    @Test
    void onlyAWholeTargetIsDiscarded() {
        final Surface color = flat(GL11.GL_RGBA8);
        final Surface both = flat(GL30.GL_DEPTH24_STENCIL8);
        assertTrue(ImageBlits.replaces(color, SIZE, SIZE, VK10.VK_IMAGE_ASPECT_COLOR_BIT));
        assertFalse(ImageBlits.replaces(color, SIZE - 1, SIZE, VK10.VK_IMAGE_ASPECT_COLOR_BIT));
        assertFalse(ImageBlits.replaces(color, SIZE, SIZE - 1, VK10.VK_IMAGE_ASPECT_COLOR_BIT));
        assertTrue(ImageBlits.replaces(both, SIZE, SIZE, DEPTH | STENCIL));
        assertFalse(ImageBlits.replaces(both, SIZE, SIZE, DEPTH));
    }
}
