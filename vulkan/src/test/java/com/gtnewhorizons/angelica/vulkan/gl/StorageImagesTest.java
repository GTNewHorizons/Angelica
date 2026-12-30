package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.glrig.Approximations;
import com.gtnewhorizons.angelica.vulkan.resource.FakeImages;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class StorageImagesTest {

    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int R32UI = GL30.GL_R32UI;
    private static final int STORAGE = VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;
    private static final int ANY = STORAGE | FormatInfo.VIEWED_AS_OTHER_FORMAT;
    private static final String NOTHING = "nothing";
    private static final String APPROXIMATED = "nothing, reported";

    private static final int D1 = GL11.GL_TEXTURE_1D;
    private static final int D1A = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int D2 = GL11.GL_TEXTURE_2D;
    private static final int D2A = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int D3 = GL12.GL_TEXTURE_3D;
    private static final int CUBE = GL13.GL_TEXTURE_CUBE_MAP;
    private static final int CUBES = GL40.GL_TEXTURE_CUBE_MAP_ARRAY;

    private static Arguments row(String label, int target, boolean layered, int layer, int declared, String expected) {
        return arguments(label, target, RGBA8, ANY, layered, layer, RGBA8, declared, expected);
    }

    private static Arguments format(String label, int texture, int features, int bound, String expected) {
        return arguments(label, D2, texture, features, false, 0, bound, D2, expected);
    }

    static Stream<Arguments> units() {
        return Stream.of(
            row("2D ignores layered and layer", D2, true, 7, D2, "0 + 1"),
            row("rectangle", GL31.GL_TEXTURE_RECTANGLE, false, 0, D2, "0 + 1"),
            row("1D", D1, false, 0, D1, "0 + 1"),
            row("1D array layered", D1A, true, 3, D1A, "0 + 12"),
            row("1D array layer", D1A, false, 3, D1, "3 + 1"),
            row("2D array layered", D2A, true, 2, D2A, "0 + 12"),
            row("2D array layer", D2A, false, 2, D2, "2 + 1"),
            row("2D array layer past the end", D2A, false, 12, D2, NOTHING),
            row("2D array of the other layering", D2A, true, 0, D2, NOTHING),
            row("3D layered", D3, true, 0, D3, "0 + 1"),
            row("3D slice", D3, false, 6, D2, "6 + 1"),
            row("3D slice past the end", D3, false, 12, D2, NOTHING),
            row("cube layered", CUBE, true, 0, CUBE, "0 + 6"),
            row("cube face", CUBE, false, 5, D2, "5 + 1"),
            row("cube array layered", CUBES, true, 0, CUBES, "0 + 12"),
            row("cube array layer-face", CUBES, false, 9, D2, "9 + 1"),
            format("another format of the same size", RGBA8, ANY, R32UI, "0 + 1"),
            format("another format of another size", RGBA8, ANY, GL30.GL_RG32F, NOTHING),
            format("a texture format that no image unit has", GL11.GL_RGB8, ANY, RGBA8, NOTHING),
            format("another format on an image without other views", RGBA8, STORAGE, R32UI, APPROXIMATED),
            format("its own format on an image without other views", RGBA8, STORAGE, RGBA8, "0 + 1"),
            format("an image that shaders cannot write", RGBA8, 0, RGBA8, APPROXIMATED),
            format("another format on a substitute", GL30.GL_R11F_G11F_B10F, ANY, R32UI, APPROXIMATED),
            format("a format the device stores larger", RGBA8, ANY, GL30.GL_R11F_G11F_B10F, APPROXIMATED));
    }

    private static ImageType declared(int target) {
        final int dimension = switch (target) {
            case D1, D1A -> Spv.SpvDim1D;
            case D3 -> Spv.SpvDim3D;
            case CUBE, CUBES -> Spv.SpvDimCube;
            default -> Spv.SpvDim2D;
        };
        return new ImageType(dimension, target == D1A || target == D2A || target == CUBES, false, false, Spvc.SPVC_BASETYPE_FP32, Spv.SpvImageFormatUnknown);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("units")
    void theUnitNamesTheLayersOfTheView(String label, int target, int texture, int features, boolean layered, int layer, int format, int declared, String expected) {
        final FakeImages images = new FakeImages(vk -> vk == VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32 ? 0 : FakeImages.ALL);
        final int height = target == D1 ? 1 : 12;
        final int depth = target == D2A || target == D3 || target == CUBES ? 12 : 1;
        final ImageVersion image = (ImageVersion) images.allocator.create("test", target, images.formats.resolve(texture, features), 12, height, depth, 1);
        final ImageUnitBinding bound = new ImageUnitBinding();
        bound.setBinding(1, 0, layered, layer, GL15.GL_READ_WRITE, format);
        final FormatInfo wanted = images.formats.resolve(format, STORAGE);
        final StorageImages units = new StorageImages(null);
        Approximations.forget(Approximation.IMAGE_UNIT);
        final boolean shown = units.select(image, target, bound, wanted, declared(declared));
        final String result;
        if (shown) result = Reflect.get(units, "baseLayer") + " + " + Reflect.get(units, "layerCount");
        else result = Approximations.reported(Approximation.IMAGE_UNIT) ? APPROXIMATED : NOTHING;
        assertEquals(expected, result);
        if (shown) assertEquals(List.of(image, GlToVk.imageViewType(declared, true), wanted.vkFormat()), List.of(units.image(), Reflect.<Integer>get(units, "viewType"), Reflect.<Integer>get(units, "vkFormat")));
    }
}
