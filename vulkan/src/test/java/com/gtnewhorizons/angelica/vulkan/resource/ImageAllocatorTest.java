package com.gtnewhorizons.angelica.vulkan.resource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.EXTImage2dViewOf3d;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ImageAllocatorTest {

    private static final int STORAGE = VK10.VK_IMAGE_USAGE_STORAGE_BIT;
    private static final int STORED = VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;
    private static final int SAMPLED_ONLY = VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK10.VK_IMAGE_USAGE_SAMPLED_BIT;
    private static final int RGBA8 = VK10.VK_FORMAT_R8G8B8A8_UNORM;
    private static final int SRGB = VK10.VK_FORMAT_R8G8B8A8_SRGB;

    private final FakeImages images = new FakeImages(format -> format == SRGB ? ~STORED : FakeImages.ALL);

    private ImageResult create(int target, int width, int height, int depth, int levels) {
        return images.allocator.create("test", target, images.formats.resolve(GL11.GL_RGBA8), width, height, depth, levels);
    }

    private ImageVersion image(int target, int glFormat, int features, int depth) {
        return assertInstanceOf(ImageVersion.class, images.allocator.create("test", target, images.formats.resolve(glFormat, features), 8, 8, depth, 1));
    }

    private FakeImages.Made made(int target, int glFormat, int depth) {
        image(target, glFormat, STORED, depth);
        return images.images.getLast();
    }

    @ParameterizedTest
    @CsvSource({
        "0x0DE1, 0, 8, 1, 1",
        "0x0DE1, 8, 8, 1, 5",
        "0x0DE1, 8, 8, 2, 1",
        "0x8513, 8, 4, 1, 1",
        "0x9009, 8, 8, 7, 1",
        "0x84F5, 8, 8, 1, 2",
        "0x0DE1, 20000, 8, 1, 1",
        "0x8C1A, 8, 8, 4096, 1"})
    void aShapeTheTargetOrTheDeviceDoesNotAllowIsATypedResult(int target, int width, int height, int depth, int levels) {
        assertEquals(ImageFailure.DIMENSIONS, create(target, width, height, depth, levels));
        assertEquals(List.of(), images.images);
    }

    @Test
    void aMissingFeatureIsNotUsed() {
        final int slices = VK11.VK_IMAGE_CREATE_2D_ARRAY_COMPATIBLE_BIT | EXTImage2dViewOf3d.VK_IMAGE_CREATE_2D_VIEW_COMPATIBLE_BIT_EXT;
        assertEquals(slices, made(GL12.GL_TEXTURE_3D, GL11.GL_RGBA8, 8).flags() & slices);
        images.features.clear();
        assertEquals(0, made(GL12.GL_TEXTURE_3D, GL11.GL_RGBA8, 8).flags() & slices);
    }

    @Test
    void aTypeThatRefusesAttachmentsStaysSampleable() {
        images.supportedUsage = usage -> usage == SAMPLED_ONLY;
        assertEquals(SAMPLED_ONLY, image(GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, 0, 1).usage());
        images.supportedUsage = _ -> false;
        assertEquals(ImageFailure.UNSUPPORTED, create(GL11.GL_TEXTURE_2D, 8, 8, 1, 1));
        final FakeImages unattachable = new FakeImages(_ -> ~VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT);
        assertEquals(ImageFailure.UNSUPPORTED, unattachable.allocator.create("test", GL30.GL_RENDERBUFFER, unattachable.formats.resolve(GL11.GL_RGBA8), 8, 8, 1, 1));
    }

    @Test
    void anSrgbImageListsItsLinearFormat() {
        final ImageVersion image = image(GL11.GL_TEXTURE_2D, GL21.GL_SRGB8_ALPHA8, 0, 1);
        assertEquals(List.of(VK10.VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT, true), List.of(image.createFlags(), images.images.getLast().listsFormats()));
    }

    @Test
    void anSrgbViewOfAStoredImageIsNotStoredTo() {
        final ImageVersion image = image(GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, STORED | FormatInfo.VIEWED_AS_OTHER_FORMAT, 1);
        assertEquals(STORAGE, image.usage() & STORAGE);
        view(image, SRGB, Swizzle.IDENTITY);
        view(image, RGBA8, Swizzle.IDENTITY);
        assertEquals(List.of(image.usage() & ~STORAGE, 0), images.viewUsages, "0 is all of the image");
    }

    private static long view(ImageVersion image, int format, int swizzle) {
        return image.view(VK10.VK_IMAGE_VIEW_TYPE_2D, format, VK10.VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1, swizzle);
    }

    @Test
    void everyPartOfItsKeyMakesAnotherView() {
        final ImageVersion image = assertInstanceOf(ImageVersion.class, images.allocator.create("test", GL30.GL_TEXTURE_2D_ARRAY, images.formats.resolve(GL11.GL_RGBA8, FormatInfo.VIEWED_AS_OTHER_FORMAT), 8, 8, 4, 4));
        final int array = VK10.VK_IMAGE_VIEW_TYPE_2D_ARRAY;
        final int color = VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        final int same = Swizzle.IDENTITY;
        final int swapped = Swizzle.compose(same, GL11.GL_BLUE, GL11.GL_GREEN, GL11.GL_RED, GL11.GL_ALPHA);
        final HashSet<Long> distinct = new HashSet<>();
        for (int round = 0; round < 2; round++) {
            distinct.add(image.view(array, RGBA8, color, 0, 4, 0, 4, same));
            distinct.add(image.view(VK10.VK_IMAGE_VIEW_TYPE_2D, RGBA8, color, 0, 4, 0, 4, same));
            distinct.add(image.view(array, SRGB, color, 0, 4, 0, 4, same));
            distinct.add(image.view(array, RGBA8, VK10.VK_IMAGE_ASPECT_DEPTH_BIT, 0, 4, 0, 4, same));
            distinct.add(image.view(array, RGBA8, color, 1, 3, 0, 4, same));
            distinct.add(image.view(array, RGBA8, color, 0, 3, 0, 4, same));
            distinct.add(image.view(array, RGBA8, color, 0, 4, 1, 3, same));
            distinct.add(image.view(array, RGBA8, color, 0, 4, 0, 3, same));
            distinct.add(image.view(array, RGBA8, color, 0, 4, 0, 4, swapped));
        }
        assertEquals(List.of(9, 9), List.of(distinct.size(), images.liveViews));
        assertEquals(SAMPLED_ONLY, images.viewUsages.getLast(), "a swizzled view is only sampled");
        image.destroy();
        assertEquals(List.of(0, 0), List.of(images.live(), images.liveViews));
        assertThrows(IllegalStateException.class, () -> view(image, RGBA8, same));
    }
}
