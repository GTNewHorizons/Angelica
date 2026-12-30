package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.ARBTextureCompressionBPTC;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.EXTTextureSRGB;
import org.lwjgl.opengl.EXTTextureSRGBR8;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.vulkan.VK10;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FormatTableTest {

    private static final int ALL = 0x7FFF_FFFF;
    private static final int FILTER = VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
    private static final int ATTACHMENT = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
    private static final int BLEND = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT;
    private static final int R = VK10.VK_COMPONENT_SWIZZLE_R;
    private static final int G = VK10.VK_COMPONENT_SWIZZLE_G;
    private static final int A = VK10.VK_COMPONENT_SWIZZLE_A;
    private static final int ZERO = VK10.VK_COMPONENT_SWIZZLE_ZERO;
    private static final int ONE = VK10.VK_COMPONENT_SWIZZLE_ONE;
    private static final int STORAGE = VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;

    private static final FormatTable FULL = new FormatTable(_ -> ALL);
    private static final List<FormatTable> ONE_FORMAT_EACH = IntStream.rangeClosed(1, VK10.VK_FORMAT_ASTC_12x12_SRGB_BLOCK).mapToObj(only -> new FormatTable(format -> format == only ? ALL : 0)).toList();

    static IntStream everyFormat() {
        return IntStream.range(0, 0x10000).filter(gl -> FULL.resolve(gl) != null);
    }

    private static FormatInfo info(FormatTable table, int gl) {
        return assertInstanceOf(FormatInfo.class, table.resolve(gl), () -> "0x" + Integer.toHexString(gl));
    }

    private static FormatTable lacking(Map<Integer, Integer> missing) {
        return new FormatTable(format -> ALL & ~missing.getOrDefault(format, 0));
    }

    private static FormatTable without(int absent) {
        return lacking(Map.of(absent, ALL));
    }

    private static List<FormatInfo> candidates(int gl) {
        return ONE_FORMAT_EACH.stream().map(table -> table.resolve(gl)).filter(FormatInfo.class::isInstance).map(FormatInfo.class::cast).toList();
    }

    @ParameterizedTest
    @MethodSource("everyFormat")
    void everyCandidateDescribesTheVulkanFormatsOwnLayout(int gl) {
        final List<FormatInfo> candidates = candidates(gl);
        assertFalse(candidates.isEmpty());
        for (FormatInfo info : candidates) {
            final int vk = info.vkFormat();
            final String name = VkFormatNames.of(vk);
            assertEquals(VkFormatNames.bytes(vk), info.texelBytes(), name);
            assertEquals(name.replace("SRGB", "UNORM"), VkFormatNames.of(FormatInfo.linearVkFormat(vk)));
            if (info.isColor()) assertEquals(numeric(VkFormatNames.numericSuffix(vk)), info.numeric(), name);
            if (info.isColor() && !info.isSubstitute()) assertEquals(info.numeric(), info.glNumeric(), name);
            final TexelLayout texels = info.texels();
            if (texels == null) continue;

            final List<VkFormatNames.Component> parts = VkFormatNames.components(vk);
            final boolean packed = name.contains("_PACK");
            final int[] bits = new int[4];
            final int[] positions = new int[4];
            for (int i = 0; i < parts.size(); i++) {
                int channel = "RGBA".indexOf(parts.get(i).letter());
                if (info.baseFormat() == GL11.GL_ALPHA && parts.size() == 1) channel = 3;
                if (info.baseFormat() == GL11.GL_LUMINANCE_ALPHA && parts.size() == 2 && channel == 1) channel = 3;
                final List<VkFormatNames.Component> below = packed ? parts.subList(i + 1, parts.size()) : parts.subList(0, i);
                bits[channel] = parts.get(i).bits();
                positions[channel] = below.stream().mapToInt(VkFormatNames.Component::bits).sum() / (packed ? 1 : 8);
            }
            assertEquals(List.of(packed, kind(VkFormatNames.numericSuffix(vk)), VkFormatNames.bytes(vk)), List.of(texels.packed(), texels.kind(), texels.texelBytes()), name);
            assertArrayEquals(bits, IntStream.range(0, 4).map(texels::bits).toArray(), name);
            assertArrayEquals(positions, IntStream.range(0, 4).map(ch -> bits[ch] == 0 ? 0 : texels.channelPositions() >>> ch * 8 & 0xFF).toArray(), name);
        }
    }

    private static NumericType numeric(String suffix) {
        return switch (suffix) {
            case "SRGB" -> NumericType.UNORM;
            case "SFLOAT", "UFLOAT" -> NumericType.FLOAT;
            default -> NumericType.valueOf(suffix);
        };
    }

    private static int kind(String suffix) {
        return switch (suffix) {
            case "UNORM", "SRGB" -> PixelCodec.K_UNORM;
            case "SNORM" -> PixelCodec.K_SNORM;
            case "UINT" -> PixelCodec.K_UINT;
            case "SINT" -> PixelCodec.K_SINT;
            default -> PixelCodec.K_FLOAT;
        };
    }

    static Stream<Object> storageRows() {
        return Stream.of(
            arguments(GL11.GL_RGBA, GL11.GL_RGBA8, VK10.VK_FORMAT_R8G8B8A8_UNORM),
            arguments(GL11.GL_RGB, GL11.GL_RGB8, VK10.VK_FORMAT_R8G8B8A8_UNORM),
            arguments(GL41.GL_RGB565, GL41.GL_RGB565, VK10.VK_FORMAT_R5G6B5_UNORM_PACK16),
            arguments(GL30.GL_R11F_G11F_B10F, GL30.GL_R11F_G11F_B10F, VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32),
            arguments(GL30.GL_DEPTH_STENCIL, GL30.GL_DEPTH24_STENCIL8, VK10.VK_FORMAT_D24_UNORM_S8_UINT),
            arguments(GL12.GL_BGRA, 0x93A1, VK10.VK_FORMAT_B8G8R8A8_UNORM),
            arguments(GL11.GL_RGBA4, GL11.GL_RGBA4, VK10.VK_FORMAT_R8G8B8A8_UNORM),
            arguments(GL11.GL_RGBA12, GL11.GL_RGBA12, VK10.VK_FORMAT_R16G16B16A16_UNORM),
            arguments(GL11.GL_LUMINANCE6_ALPHA2, GL11.GL_LUMINANCE8_ALPHA8, VK10.VK_FORMAT_R8G8_UNORM),
            arguments(GL11.GL_INTENSITY12, GL11.GL_INTENSITY16, VK10.VK_FORMAT_R16_UNORM),
            arguments(GL30.GL_RGB9_E5, GL30.GL_RGB9_E5, VK10.VK_FORMAT_E5B9G9R9_UFLOAT_PACK32),
            arguments(GL31.GL_R16_SNORM, GL31.GL_R16_SNORM, VK10.VK_FORMAT_R16_SNORM),
            arguments(GL30.GL_RGB16UI, GL30.GL_RGB16UI, VK10.VK_FORMAT_R16G16B16A16_UINT),
            arguments(EXTTextureSRGBR8.GL_SR8_EXT, EXTTextureSRGBR8.GL_SR8_EXT, VK10.VK_FORMAT_R8_SRGB),
            arguments(GL30.GL_COMPRESSED_RG_RGTC2, GL30.GL_RG8, VK10.VK_FORMAT_R8G8_UNORM),
            arguments(EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT, GL11.GL_RGB8, VK10.VK_FORMAT_R8G8B8A8_UNORM),
            arguments(EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT5_EXT, GL21.GL_SRGB8_ALPHA8, VK10.VK_FORMAT_R8G8B8A8_SRGB),
            arguments(ARBTextureCompressionBPTC.GL_COMPRESSED_RGB_BPTC_SIGNED_FLOAT_ARB, GL30.GL_RGB16F, VK10.VK_FORMAT_R16G16B16A16_SFLOAT),
            arguments(GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT24, VK10.VK_FORMAT_X8_D24_UNORM_PACK32),
            arguments(GL11.GL_STENCIL_INDEX, GL30.GL_STENCIL_INDEX8, VK10.VK_FORMAT_S8_UINT));
    }

    @ParameterizedTest
    @MethodSource("storageRows")
    void theFirstCandidateAndTheReportedFormat(int gl, int sized, int vk) {
        final FormatInfo info = info(FULL, gl);
        assertEquals(List.of(sized, vk, false), List.of(info.glFormat(), info.vkFormat(), info.isSubstitute()));
    }

    @Test
    void whatNoStorageCanDoHasNoFormat() {
        final FormatTable table = new FormatTable(_ -> ALL & ~(FILTER | STORAGE));
        assertNull(table.resolve(0x12345));
        assertNull(table.resolve(GL30.GL_R16, FILTER));
        assertNull(table.resolve(GL11.GL_RGBA8, STORAGE));
        assertNull(FULL.resolve(GL21.GL_SRGB8_ALPHA8, STORAGE));
    }

    static Stream<Object> choices() {
        final int r16 = VK10.VK_FORMAT_R16_UNORM;
        final int r32f = VK10.VK_FORMAT_R32_SFLOAT;
        final int d32f = VK10.VK_FORMAT_D32_SFLOAT;
        final int rgb10a2ui = VK10.VK_FORMAT_A2B10G10R10_UINT_PACK32;
        return Stream.of(
            arguments("the next lossless one", GL30.GL_DEPTH24_STENCIL8, 0, Map.of(VK10.VK_FORMAT_D24_UNORM_S8_UINT, ALL), VK10.VK_FORMAT_D32_SFLOAT_S8_UINT, false),
            arguments("one that is filtered", GL30.GL_R16, 0, Map.of(r16, FILTER), r32f, false),
            arguments("precision before filtering", GL30.GL_R16, 0, Map.of(r16, FILTER, r32f, FILTER), r16, false),
            arguments("filtering where it is required", GL30.GL_R16, FILTER, Map.of(r16, FILTER, r32f, FILTER), VK10.VK_FORMAT_R16_SFLOAT, true),
            arguments("precision before blending", GL30.GL_R16, 0, Map.of(r16, BLEND, r32f, BLEND), r16, false),
            arguments("a wide one before a lossy one", GL11.GL_ALPHA16, 0, Map.of(r16, FILTER, r32f, FILTER), VK10.VK_FORMAT_R16G16B16A16_UNORM, false),
            arguments("float depth without a filter", GL30.GL_DEPTH_COMPONENT32F, 0, Map.of(d32f, FILTER), d32f, false),
            arguments("one that is rendered to", GL31.GL_RGBA8_SNORM, 0, Map.of(VK10.VK_FORMAT_R8G8B8A8_SNORM, ATTACHMENT | BLEND), VK10.VK_FORMAT_R16G16B16A16_SFLOAT, false),
            arguments("integers are neither filtered nor blended", GL33.GL_RGB10_A2UI, 0, Map.of(rgb10a2ui, FILTER | BLEND), rgb10a2ui, false),
            arguments("alpha that is only sampled", GL11.GL_ALPHA8, 0, Map.of(), VK10.VK_FORMAT_R8_UNORM, false),
            arguments("alpha that is rendered to", GL11.GL_ALPHA8, ATTACHMENT, Map.of(), VK10.VK_FORMAT_R8G8B8A8_UNORM, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("choices")
    void theChoiceWithoutSomeFeatures(String name, int gl, int required, Map<Integer, Integer> missing, int vk, boolean lossy) {
        final FormatInfo info = assertInstanceOf(FormatInfo.class, lacking(missing).resolve(gl, required));
        assertEquals(List.of(vk, lossy), List.of(info.vkFormat(), info.losesPrecision()));
    }

    static Stream<Object> uploadRows() {
        return Stream.of(
            arguments(GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, GL11.GL_RGBA16),
            arguments(GL11.GL_RGB, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, GL11.GL_RGB10),
            arguments(GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5, GL41.GL_RGB565),
            arguments(GL11.GL_ALPHA, GL11.GL_UNSIGNED_SHORT, GL11.GL_ALPHA16),
            arguments(GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, GL11.GL_RGB10_A2),
            arguments(GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_10_10_10_2, GL11.GL_RGB10_A2),
            arguments(GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_5_5_1, GL11.GL_RGB5),
            arguments(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_5_5_1, GL11.GL_RGB5_A1),
            arguments(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV, GL11.GL_RGB5_A1),
            arguments(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4, GL11.GL_RGBA4),
            arguments(GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_SHORT, GL11.GL_LUMINANCE16),
            arguments(GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_SHORT, GL11.GL_LUMINANCE16_ALPHA16),
            arguments(GL11.GL_RED, GL11.GL_UNSIGNED_SHORT, GL30.GL_R16),
            arguments(GL30.GL_RG, GL11.GL_UNSIGNED_SHORT, GL30.GL_RG16),
            arguments(GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, GL14.GL_DEPTH_COMPONENT16),
            arguments(GL11.GL_RGB, GL11.GL_UNSIGNED_SHORT, GL11.GL_RGB8),
            arguments(GL11.GL_RGBA8, GL11.GL_UNSIGNED_SHORT, GL11.GL_RGBA8));
    }

    @ParameterizedTest
    @MethodSource("uploadRows")
    void anUnsizedFormatFollowsTheUploadType(int gl, int type, int sized) {
        assertEquals(sized, assertInstanceOf(FormatInfo.class, FULL.resolveUpload(gl, type)).glFormat());
    }

    private static float[] stored(FormatInfo info, float... rgba) {
        final int[] out = new int[4];
        info.storageColor(IntStream.range(0, 4).map(i -> Float.floatToRawIntBits(rgba[i])).toArray(), out);
        final float[] floats = new float[4];
        for (int i = 0; i < 4; i++) {
            floats[i] = Float.intBitsToFloat(out[i]);
        }
        return floats;
    }

    static Stream<Object> swizzleRows() {
        final int none = VK10.VK_FORMAT_UNDEFINED;
        return Stream.of(
            arguments(EXTTextureSRGBR8.GL_SR8_EXT, ATTACHMENT, none, new int[] {R, G, VK10.VK_COMPONENT_SWIZZLE_B, A}),
            arguments(EXTTextureSRGBR8.GL_SR8_EXT, 0, VK10.VK_FORMAT_R8_SRGB, new int[] {R, ZERO, ZERO, ONE}),
            arguments(GL11.GL_ALPHA8, ATTACHMENT, none, new int[] {ONE, ONE, ONE, A}),
            arguments(GL11.GL_LUMINANCE8_ALPHA8, ATTACHMENT, none, new int[] {R, R, R, A}));
    }

    @ParameterizedTest
    @MethodSource("swizzleRows")
    void theBaseSwizzle(int gl, int required, int absent, int[] expected) {
        final int swizzle = assertInstanceOf(FormatInfo.class, without(absent).resolve(gl, required)).viewSwizzle();
        assertArrayEquals(expected, IntStream.range(0, 4).map(i -> Swizzle.component(swizzle, i)).toArray());
    }

    static Stream<Object> storageColorRows() {
        final float[] color = {0.1f, 0.2f, 0.3f, 0.4f};
        final float[] beyond = {2.0f, -3.0f, 0.5f, -0.5f};
        final int none = VK10.VK_FORMAT_UNDEFINED;
        return Stream.of(
            arguments(GL11.GL_ALPHA8, 0, none, color, new float[] {0.4f, 0.0f, 0.0f, 1.0f}),
            arguments(GL11.GL_ALPHA8, ATTACHMENT, none, color, new float[] {1.0f, 1.0f, 1.0f, 0.4f}),
            arguments(GL11.GL_LUMINANCE8_ALPHA8, 0, none, color, new float[] {0.1f, 0.4f, 0.0f, 1.0f}),
            arguments(GL11.GL_LUMINANCE8_ALPHA8, ATTACHMENT, none, color, new float[] {0.1f, 0.1f, 0.1f, 0.4f}),
            arguments(GL31.GL_RGBA8_SNORM, 0, VK10.VK_FORMAT_R8G8B8A8_SNORM, beyond, new float[] {1.0f, -1.0f, 0.5f, -0.5f}),
            arguments(GL11.GL_RGBA16, 0, VK10.VK_FORMAT_R16G16B16A16_UNORM, beyond, new float[] {1.0f, 0.0f, 0.5f, 0.0f}));
    }

    @ParameterizedTest
    @MethodSource("storageColorRows")
    void aClearColorIsClampedAndGoesToTheChannelsThatHoldIt(int gl, int required, int absent, float[] color, float[] expected) {
        assertArrayEquals(expected, stored(assertInstanceOf(FormatInfo.class, without(absent).resolve(gl, required)), color));
    }

    @Test
    void anIntegerColorGoesToTheChannelsThatHoldIt() {
        final int[] out = new int[4];
        info(FULL, GL30.GL_RGB8UI).storageColor(new int[] {2, 3, 4, 5}, out);
        assertArrayEquals(new int[] {2, 3, 4, 1}, out);
    }

    @Test
    void depthAndStencilAspects() {
        final int depth = VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        final int stencil = VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        final FormatInfo combined = info(FULL, GL30.GL_DEPTH32F_STENCIL8);
        final FormatInfo substituted = info(without(VK10.VK_FORMAT_S8_UINT), GL30.GL_STENCIL_INDEX8);
        assertEquals(List.of(depth | stencil, 4, 1, stencil, depth | stencil), List.of(combined.glAspects(), combined.copyBytes(depth), combined.copyBytes(stencil), substituted.glAspects(), substituted.storageAspects()));
    }

    static Stream<Object> sizeRows() {
        return Stream.of(
            arguments(GL11.GL_RGB8, VK10.VK_FORMAT_UNDEFINED, sizes(8, 8, 8, 0, 0, 0, 0, 0)),
            arguments(GL11.GL_RGBA4, VK10.VK_FORMAT_UNDEFINED, sizes(8, 8, 8, 8, 0, 0, 0, 0)),
            arguments(GL11.GL_RGB10, VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32, sizes(16, 16, 16, 0, 0, 0, 0, 0)),
            arguments(GL11.GL_ALPHA8, VK10.VK_FORMAT_UNDEFINED, sizes(0, 0, 0, 8, 0, 0, 0, 0)),
            arguments(GL11.GL_LUMINANCE8_ALPHA8, VK10.VK_FORMAT_UNDEFINED, sizes(0, 0, 0, 8, 8, 0, 0, 0)),
            arguments(GL11.GL_INTENSITY16, VK10.VK_FORMAT_UNDEFINED, sizes(0, 0, 0, 0, 0, 16, 0, 0)),
            arguments(GL14.GL_DEPTH_COMPONENT32, VK10.VK_FORMAT_UNDEFINED, sizes(0, 0, 0, 0, 0, 0, 32, 0)),
            arguments(GL14.GL_DEPTH_COMPONENT24, VK10.VK_FORMAT_X8_D24_UNORM_PACK32, sizes(0, 0, 0, 0, 0, 0, 24, 0)),
            arguments(GL30.GL_DEPTH24_STENCIL8, VK10.VK_FORMAT_D24_UNORM_S8_UINT, sizes(0, 0, 0, 0, 0, 0, 24, 8)),
            arguments(GL30.GL_DEPTH24_STENCIL8, VK10.VK_FORMAT_UNDEFINED, sizes(0, 0, 0, 0, 0, 0, 24, 8)));
    }

    private static FormatInfo.GlSizes sizes(int red, int green, int blue, int alpha, int luminance, int intensity, int depth, int stencil) {
        return new FormatInfo.GlSizes(red, green, blue, alpha, luminance, intensity, depth, stencil, 0);
    }

    @ParameterizedTest
    @MethodSource("sizeRows")
    void sizesAreThoseOfTheChosenStorage(int gl, int absent, FormatInfo.GlSizes expected) {
        assertEquals(expected, info(without(absent), gl).sizes());
    }
}
