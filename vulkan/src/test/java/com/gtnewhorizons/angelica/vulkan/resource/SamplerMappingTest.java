package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping.Desc;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping.Limits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class SamplerMappingTest {

    static final Limits FULL = new Limits(16, 15, true, true, false);
    private static final Limits NONE = new Limits(16, 2.999f, false, false, false);
    private static final Limits ROUGH_BIAS = new Limits(16, 2.999f, true, true, false);
    private static final Limits NON_SEAMLESS = new Limits(16, 15, true, true, true);

    private static final FormatTable FORMATS = new FormatTable(_ -> 0x7FFF_FFFF);
    private static final FormatTable UNFILTERABLE = new FormatTable(_ -> 0x7FFF_FFFF & ~VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT);
    private static final FormatTable WITHOUT_D24 = new FormatTable(format -> format == VK10.VK_FORMAT_X8_D24_UNORM_PACK32 ? 0 : 0x7FFF_FFFF);
    private static final int COLOR = VK10.VK_IMAGE_ASPECT_COLOR_BIT;
    private static final int DEPTH = VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
    private static final int STENCIL = VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
    private static final int D24 = GL14.GL_DEPTH_COMPONENT24;
    private static final int D24S8 = GL30.GL_DEPTH24_STENCIL8;
    private static final int UI8 = GL30.GL_RGBA8UI;
    private static final int LINEAR_MIPMAPS = GL11.GL_LINEAR_MIPMAP_LINEAR;

    private static final int REPEAT = VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT;
    private static final int MIRRORED = VK10.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
    private static final int EDGE = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    private static final int BORDER = VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
    private static final int MIRROR_CLAMP = VK12.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE;

    private static final Function<Desc, Object> FILTERS = d -> List.of(d.minFilter, d.magFilter, d.mipmapMode, d.maxAnisotropy);
    private static final Function<Desc, Object> LODS = d -> List.of(d.minLod, d.maxLod);
    private static final Function<Desc, Object> BIAS = d -> d.mipLodBias;
    private static final Function<Desc, Object> ADDRESSES = d -> List.of(d.addressU, d.addressV, d.addressW, d.nonSeamless);
    private static final Function<Desc, Object> FIXED = d -> d.borderColor;

    private final SamplerState state = new SamplerState();
    private final Desc desc = new Desc();
    private Limits limits = FULL;
    private int target = GL11.GL_TEXTURE_2D;
    private FormatInfo format = FORMATS.resolve(GL11.GL_RGBA8);
    private int aspect = COLOR;
    private int swizzle = Swizzle.IDENTITY;
    private boolean shadow;

    @AfterEach
    void forgetReports() {
        Reflect.setStatic(Approximation.class, "reported", 0L);
    }

    private void map() {
        new SamplerMapping(limits).map(state, false, shadow, target, format, aspect, swizzle, desc);
    }

    private void format(FormatTable table, int glFormat, int sampledAspect) {
        format = table.resolve(glFormat);
        aspect = sampledAspect;
        swizzle = format.viewSwizzle();
    }

    private void compared() {
        format(FORMATS, D24, DEPTH);
        shadow = true;
    }

    private static Arguments row(String name, Consumer<SamplerMappingTest> given, Function<Desc, Object> field, Object expected) {
        return arguments(name, given, null, field, expected);
    }

    private static Arguments filters(String name, int min, int mag, int vkMin, int vkMag, int mipmaps) {
        return row(name, t -> {
            t.state.minFilter = min;
            t.state.magFilter = mag;
        }, FILTERS, List.of(vkMin, vkMag, mipmaps, 1f));
    }

    private static Arguments nearest(String name, int glFormat, int aspect) {
        return row(name, t -> {
            t.format(FORMATS, glFormat, aspect);
            t.state.minFilter = LINEAR_MIPMAPS;
            t.state.maxAnisotropy = 8;
        }, FILTERS, List.of(0, 0, 0, 1f));
    }

    private static Arguments lods(String name, int minFilter, float min, float max, float expectedMin, float expectedMax) {
        return row(name, t -> {
            t.state.minFilter = minFilter;
            t.state.minLod = min;
            t.state.maxLod = max;
        }, LODS, List.of(expectedMin, expectedMax));
    }

    private static Arguments bias(String name, Limits limits, float bias, float expected) {
        return row(name, t -> {
            t.limits = limits;
            t.state.lodBias = bias;
        }, BIAS, expected);
    }

    private static Arguments anisotropy(float asked, float expected) {
        return row("anisotropy " + asked, t -> t.state.maxAnisotropy = asked, d -> d.maxAnisotropy, expected);
    }

    static Stream<Arguments> filtersAndLevels() {
        final int linear = GL11.GL_LINEAR;
        return Stream.of(
            filters("linear in the nearest level", GL11.GL_LINEAR_MIPMAP_NEAREST, GL11.GL_NEAREST, 1, 0, 0),
            filters("nearest texels of two levels", GL11.GL_NEAREST_MIPMAP_LINEAR, linear, 0, 1, 1),
            nearest("integers are not filtered", GL30.GL_R32I, COLOR),
            nearest("the stencil is not filtered", D24S8, STENCIL),
            lods("a range below the first level", LINEAR_MIPMAPS, -1000, -2, 0, 0),
            lods("an empty range", LINEAR_MIPMAPS, 6, 2, 6, 6),
            lods("no levels", linear, -1000, 1000, 0, 0.25f),
            lods("a range above the only level", linear, 2, 9, 0.25f, 0.25f),
            lods("animated limits make few samplers", LINEAR_MIPMAPS, 1.0001f, 2.4999f, 1, 2.5f),
            lods("no numbers", LINEAR_MIPMAPS, Float.NaN, Float.NaN, 0, 1000),
            bias("a bias above the limit", FULL, 40, 15),
            bias("a bias below the limit", FULL, -40, -15),
            bias("a bias that rounds up stays within the limit", ROUGH_BIAS, 10, 2.999f),
            bias("an animated bias makes few samplers", FULL, 0.5001f, 0.5f),
            bias("no bias needs no feature", NONE, Float.NaN, 0f),
            arguments("a bias without the feature", (Consumer<SamplerMappingTest>) t -> {
                t.limits = NONE;
                t.state.lodBias = 1;
            }, Approximation.LOD_BIAS, BIAS, 0f),
            arguments("a format that is not filtered", (Consumer<SamplerMappingTest>) t -> {
                t.format(UNFILTERABLE, GL30.GL_RGBA32F, COLOR);
                t.state.minFilter = LINEAR_MIPMAPS;
            }, Approximation.LINEAR_FILTER, (Function<Desc, Object>) d -> List.of(d.minFilter, d.magFilter, d.mipmapMode, d.maxLod), List.of(0, 0, 0, 1000f)),
            row("a compare of a format that is not filtered", t -> {
                t.format(UNFILTERABLE, GL30.GL_DEPTH_COMPONENT32F, DEPTH);
                t.shadow = true;
            }, d -> d.magFilter, 1),
            anisotropy(64, 16), anisotropy(4, 4), anisotropy(Float.NaN, 1),
            row("a color is not compared", t -> t.shadow = true, d -> d.compareEnable, false));
    }

    private static Arguments wraps(String name, Limits limits, int target, int s, int t, int r, List<Object> expected) {
        return row(name, wrapped(limits, target, s, t, r), ADDRESSES, expected);
    }

    private static Consumer<SamplerMappingTest> wrapped(Limits limits, int target, int s, int t, int r) {
        return test -> {
            test.limits = limits;
            test.target = target;
            test.state.wrapS = s;
            test.state.wrapT = t;
            test.state.wrapR = r;
        };
    }

    static Stream<Arguments> wrapModes() {
        final int repeat = GL11.GL_REPEAT;
        final int clamp = GL44.GL_MIRROR_CLAMP_TO_EDGE;
        final int cube = GL13.GL_TEXTURE_CUBE_MAP;
        return Stream.of(
            wraps("each axis its own", FULL, GL12.GL_TEXTURE_3D, GL14.GL_MIRRORED_REPEAT, GL13.GL_CLAMP_TO_BORDER, clamp, List.of(MIRRORED, BORDER, MIRROR_CLAMP, false)),
            wraps("a line has one axis", NONE, GL30.GL_TEXTURE_1D_ARRAY, repeat, clamp, clamp, List.of(REPEAT, EDGE, EDGE, false)),
            wraps("a plane has two", NONE, GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_CLAMP_TO_EDGE, repeat, clamp, List.of(EDGE, REPEAT, EDGE, false)),
            arguments("a mirrored clamp without the feature", wrapped(NONE, GL12.GL_TEXTURE_3D, clamp, repeat, clamp), Approximation.MIRROR_CLAMP, ADDRESSES, List.of(MIRRORED, REPEAT, MIRRORED, false)),
            arguments("a cube without the extension", wrapped(NONE, cube, clamp, repeat, repeat), Approximation.CUBE_MAP_EDGES, ADDRESSES, List.of(EDGE, EDGE, EDGE, false)),
            wraps("a cube with edges", NON_SEAMLESS, cube, repeat, repeat, repeat, List.of(REPEAT, REPEAT, EDGE, true)));
    }

    private static Consumer<SamplerMappingTest> border(int glFormat, float r, float g, float b, float a) {
        return t -> {
            t.format(FORMATS, glFormat, t.aspect);
            t.state.wrapS = GL13.GL_CLAMP_TO_BORDER;
            t.state.border(r, g, b, a);
        };
    }

    private static Consumer<SamplerMappingTest> depth(float r, float others, boolean compare) {
        return border(D24, r, others, others, others).andThen(t -> {
            t.aspect = DEPTH;
            if (compare) t.compared();
        });
    }

    private static Consumer<SamplerMappingTest> redAndBlueSwapped(Consumer<SamplerMappingTest> given) {
        return given.andThen(t -> t.swizzle = Swizzle.compose(t.format.viewSwizzle(), GL11.GL_BLUE, GL11.GL_GREEN, GL11.GL_RED, GL11.GL_ALPHA));
    }

    private static Arguments closest(String name, Consumer<SamplerMappingTest> given, int expected) {
        return arguments(name, given, Approximation.BORDER_COLOR, FIXED, expected);
    }

    static Stream<Arguments> borders() {
        final int rgba8 = GL11.GL_RGBA8;
        final int alpha8 = GL11.GL_ALPHA8;
        final int transparent = VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK;
        final int black = VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK;
        final int white = VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE;
        return Stream.of(
            row("nothing", border(rgba8, 0, 0, 0, 0), FIXED, transparent),
            row("white", border(rgba8, 2, 9, 1, 3), FIXED, white),
            row("no green in one channel", border(GL30.GL_R8, 0, 0.5f, 0.5f, 0), FIXED, black),
            row("no alpha in three channels", border(GL11.GL_RGB8, 0, 0, 0, 0), FIXED, black),
            row("red is the luminance", border(GL11.GL_LUMINANCE8, 1, 0, 0, 0), FIXED, white),
            row("alpha is white elsewhere", border(alpha8, 0, 0, 0, 1), FIXED, white),
            row("no integer", border(UI8, 0, 0, 0, 0), FIXED, VK10.VK_BORDER_COLOR_INT_TRANSPARENT_BLACK),
            row("a compare reads red only", depth(1, 0.3f, true), FIXED, white),
            row("a compare with depth 0", depth(0, 0.3f, true), FIXED, black),
            row("a depth above 1 in a float format", depth(2, 0, true).andThen(t -> t.format(WITHOUT_D24, D24, DEPTH)), FIXED, white),
            row("a depth below 0 in a float format", depth(-1, 0, true).andThen(t -> t.format(WITHOUT_D24, D24, DEPTH)), FIXED, black),
            row("no alpha", border(alpha8, 0, 0, 0, 0), FIXED, transparent),
            row("white depth", depth(1, 1, false), FIXED, white),
            row("white in one channel", border(GL30.GL_R8, 1, 1, 1, 1), FIXED, white),
            row("white in two channels", border(GL30.GL_RG8, 1, 1, 1, 1), FIXED, white),
            row("one as an integer", border(UI8, 1, 1, 1, 1), FIXED, VK10.VK_BORDER_COLOR_INT_OPAQUE_WHITE),
            closest("five as an integer", border(UI8, 5, 5, 5, 5), VK10.VK_BORDER_COLOR_INT_OPAQUE_WHITE),
            closest("nearly white", border(rgba8, 0.9f, 0.8f, 0.9f, 1), white),
            closest("nearly black", border(rgba8, 0.2f, 0.1f, 0, 1), black),
            closest("nearly nothing", border(rgba8, 0.2f, 0.1f, 0, 0.1f), transparent),
            closest("only the depth counts", depth(0.7f, 0, false), white),
            closest("a view of luminance and alpha changes the color", border(GL11.GL_LUMINANCE8_ALPHA8, 0, 0, 0, 1), black),
            closest("a swizzle changes the color", redAndBlueSwapped(border(rgba8, 1, 0, 0, 1)), black),
            closest("a swizzle changes the integers", redAndBlueSwapped(border(UI8, 1, 0, 0, 1)), VK10.VK_BORDER_COLOR_INT_OPAQUE_BLACK));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"filtersAndLevels", "wrapModes", "borders"})
    void aGlSamplerBecomesOneOfVulkan(String name, Consumer<SamplerMappingTest> given, Approximation report, Function<Desc, Object> field, Object expected) {
        given.accept(this);
        forgetReports();
        map();
        assertEquals(expected, field.apply(desc));
        assertEquals(report == null ? 0L : 1L << report.ordinal(), Reflect.<Long>getStatic(Approximation.class, "reported"));
    }

    @Test
    void negativeZeroMakesTheSameKeyAsZero() {
        final Desc[] both = new Desc[2];
        for (int i = 0; i < 2; i++) {
            final float zero = i == 0 ? 0.0f : -0.0f;
            state.minFilter = GL11.GL_NEAREST_MIPMAP_NEAREST;
            state.minLod = state.maxLod = state.lodBias = zero;
            border(GL11.GL_RGBA8, zero, 0.5f, zero, 0.5f).accept(this);
            map();
            both[i] = desc.copy();
        }
        assertEquals(both[0], both[1]);
        assertEquals(both[0].hashCode(), both[1].hashCode());
    }

    @Test
    void everyFieldIsPartOfTheKeyAndOfItsCopy() throws IllegalAccessException {
        for (Field field : Desc.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
            final Desc other = new Desc();
            if (field.getType() == boolean.class) field.setBoolean(other, true);
            else if (field.getType() == float.class) field.setFloat(other, 1);
            else field.setInt(other, 77);
            assertNotEquals(new Desc(), other, field.getName());
            assertEquals(other, other.copy(), field.getName());
        }
    }
}
