package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.suite.Tex.Kind;
import com.gtnewhorizons.angelica.glsm.texture.TextureStaging;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class TextureSuite extends GlSuite {

    private static final int T1D = GL11.GL_TEXTURE_1D;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int T3D = GL12.GL_TEXTURE_3D;
    private static final int LINES = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int RECT = GL31.GL_TEXTURE_RECTANGLE;
    private static final int TB = GL31.GL_TEXTURE_BUFFER;
    private static final int UNPACK = GL21.GL_PIXEL_UNPACK_BUFFER;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int FLOAT = GL11.GL_FLOAT;
    private static final int DEPTH = GL11.GL_DEPTH_COMPONENT;

    private static void unpack(int rowLength, int imageHeight, int skipPixels, int skipRows, int skipImages) {
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, rowLength);
        GLSMTextures.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, imageHeight);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, skipPixels);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, skipRows);
        GLSMTextures.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, skipImages);
    }

    private static void upload(int target, int level, boolean whole, int[] b, int format, ByteBuffer pixels, long offset) {
        if (whole && pixels != null) {
            Tex.define(target, level, RGBA8, b[3], b[4], b[5], format, UBYTE, pixels);
        } else if (whole) {
            switch (target) {
                case T1D -> GLSMTextures.glTexImage1D(target, level, RGBA8, b[3], 0, format, UBYTE, offset);
                case T2D, LINES -> GLSMTextures.glTexImage2D(target, level, RGBA8, b[3], b[4], 0, format, UBYTE, offset);
                default -> GLSMTextures.glTexImage3D(target, level, RGBA8, b[3], b[4], b[5], 0, format, UBYTE, offset);
            }
        } else if (pixels != null) {
            switch (target) {
                case T1D -> GLSMTextures.glTexSubImage1D(target, level, b[0], b[3], format, UBYTE, pixels);
                case T2D, LINES -> GLSMTextures.glTexSubImage2D(target, level, b[0], b[1], b[3], b[4], format, UBYTE, pixels);
                default -> GLSMTextures.glTexSubImage3D(target, level, b[0], b[1], b[2], b[3], b[4], b[5], format, UBYTE, pixels);
            }
        } else {
            switch (target) {
                case T1D -> GLSMTextures.glTexSubImage1D(target, level, b[0], b[3], format, UBYTE, offset);
                case T2D, LINES -> GLSMTextures.glTexSubImage2D(target, level, b[0], b[1], b[3], b[4], format, UBYTE, offset);
                default -> GLSMTextures.glTexSubImage3D(target, level, b[0], b[1], b[2], b[3], b[4], b[5], format, UBYTE, offset);
            }
        }
    }

    @ParameterizedTest(name = "{0}, space between the images: {1}")
    @CsvSource({"LINE, false", "FLAT, false", "LINE_ARRAY, false", "VOLUME, false", "VOLUME, true", "FLAT_ARRAY, false", "FLAT_ARRAY, true", "CUBE_ARRAY, false", "CUBE_ARRAY, true"})
    void theUnpackStateGivesEachTexelItsPlace(Kind kind, boolean apart) {
        for (int i = 0; i < 16; i++) assertUnpacked(kind, i % 2, (i & 2) == 0, (i >> 2 & 1) + 3, 1 << (i + (i >> 2) & 3), apart, i >= 8);
    }

    private void assertUnpacked(Kind kind, int level, boolean whole, int components, int alignment, boolean apart, boolean pixelBuffer) {
        final int stride = (7 * components + alignment - 1) / alignment * alignment;
        final int skipRows = kind == Kind.LINE ? 0 : 1;
        final int skipImages = apart ? 1 : 0;
        final int start = pixelBuffer ? 16 : 0;
        final byte[] data = Buf.pattern(start + stride * 8 * 8, 5);
        final int target = kind.target;
        final int[] size = kind.extent(level);
        final int[] box = new int[6];
        for (int i = 0; i < 3; i++) {
            box[i] = whole || size[i] == 1 ? 0 : 1;
            box[i + 3] = size[i] - box[i];
        }
        final int imageHeight = apart ? 7 : box[4];
        final int texture = tex.texture(target);
        Tex.maxLevel(target, 1);
        for (int i = 0; i < 2; i++) {
            final int[] e = kind.extent(i);
            Tex.define(target, i, RGBA8, e[0], e[1], e[2], RGBA, UBYTE, Buf.words(Tex.texels(e[0], e[1] * e[2], Tex::texel)));
        }
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, alignment);
        unpack(7, apart ? 7 : 0, 2, skipRows, skipImages);
        if (pixelBuffer) GLSMBuffers.glBindBuffer(UNPACK, buf.filled(Buf.direct(data)));
        upload(target, level, whole, box, components == 3 ? GL11.GL_RGB : RGBA, pixelBuffer ? null : Buf.direct(data), start);
        GLSMBuffers.glBindBuffer(UNPACK, 0);
        unpack(0, 0, 0, 0, 0);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        Tex.assertTexels(size[0], (x, row) -> {
            final int y = row % size[1] - box[1];
            final int z = row / size[1] - box[2];
            if (x < box[0] || y < 0 || z < 0) return texel(x, row);
            final int at = start + ((z + skipImages) * imageHeight + y + skipRows) * stride + (x - box[0] + 2) * components;
            return rgba(data[at] & 0xFF, data[at + 1] & 0xFF, data[at + 2] & 0xFF, components == 3 ? 255 : data[at + 3] & 0xFF);
        }, draw.texels(target, texture, level, size[0], size[1], size[2]), (whole ? "all" : "a part") + " of level " + level + ", " + components + " components, alignment " + alignment + ", from a pixel buffer: " + pixelBuffer);
    }

    @Test
    void swappedShortsStartAtTheSkippedImage() {
        final double[] shorts = new double[3 * 3 * 4];
        for (int i = 0; i < shorts.length; i++) shorts[i] = 0x1100 + i * 0x0203;
        tex.texture(T3D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_TRUE);
        unpack(0, 3, 0, 0, 1);
        Tex.define(T3D, 0, GL30.GL_R16, 3, 2, 2, GL11.GL_RED, GL11.GL_UNSIGNED_SHORT, Buf.elements(GL11.GL_UNSIGNED_SHORT, shorts));
        final float[] out = draw.fetch(12, "uniform sampler3D tex;", "texelFetch(tex, ivec3(i % 3, i / 3 % 2, i / 6), 0)");
        for (int i = 0; i < 12; i++) assertEquals((Short.reverseBytes((short) shorts[12 + i / 6 * 12 + i / 3 % 2 * 4 + i % 3]) & 0xFFFF) / 65535f, out[i * 4], 1e-5f, "texel " + i);
    }

    static Stream<Arguments> formats() {
        return Stream.of(
            Arguments.of("RGBA8", RGBA8, RGBA, UBYTE), Arguments.of("RGBA8 as BGRA words", RGBA8, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV),
            Arguments.of("RGB8", GL11.GL_RGB8, GL11.GL_RGB, UBYTE), Arguments.of("RG8", GL30.GL_RG8, GL30.GL_RG, UBYTE), Arguments.of("R8", GL30.GL_R8, GL11.GL_RED, UBYTE),
            Arguments.of("RG8_SNORM", GL31.GL_RG8_SNORM, GL30.GL_RG, GL11.GL_BYTE), Arguments.of("SRGB8_ALPHA8", GL21.GL_SRGB8_ALPHA8, RGBA, UBYTE),
            Arguments.of("R16", GL30.GL_R16, GL11.GL_RED, GL11.GL_UNSIGNED_SHORT), Arguments.of("RGB565", GL11.GL_RGB, GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5),
            Arguments.of("RGB10_A2", GL11.GL_RGB10_A2, RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV), Arguments.of("R11F_G11F_B10F", GL30.GL_R11F_G11F_B10F, GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV),
            Arguments.of("RGB16F", GL30.GL_RGB16F, GL11.GL_RGB, GL30.GL_HALF_FLOAT), Arguments.of("RGBA16F", GL30.GL_RGBA16F, RGBA, GL30.GL_HALF_FLOAT),
            Arguments.of("RGB32F", GL30.GL_RGB32F, GL11.GL_RGB, FLOAT), Arguments.of("RGBA32F", GL30.GL_RGBA32F, RGBA, FLOAT),
            Arguments.of("R32UI", GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT), Arguments.of("RGB32UI", GL30.GL_RGB32UI, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_INT),
            Arguments.of("RGBA8I", GL30.GL_RGBA8I, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE),
            Arguments.of("DEPTH_COMPONENT16", GL14.GL_DEPTH_COMPONENT16, DEPTH, GL11.GL_UNSIGNED_SHORT), Arguments.of("DEPTH_COMPONENT32F", GL30.GL_DEPTH_COMPONENT32F, DEPTH, FLOAT),
            Arguments.of("DEPTH24_STENCIL8", GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("formats")
    void whatIsUploadedIsReadBack(String name, int internalFormat, int format, int type) {
        final byte[] data = Buf.exact(format, type, 15);
        final int texture = tex.texture(T2D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        Tex.define(T2D, 0, internalFormat, 5, 3, 1, format, type, Buf.direct(data));
        assertArrayEquals(data, buf.packed(data.length, () -> GLSMTextures.glGetTexImage(T2D, 0, format, type, 0L)), "into a pack buffer");
        assertArrayEquals(data, Tex.level(T2D, texture, 0, format, type, data.length), "into client memory");
    }

    private record Texels(int format, int type, double... elements) {}

    private record Conversion(String name, int internalFormat, Texels uploaded, Texels read) {
        @Override public String toString() {
            return name;
        }
    }

    static Stream<Conversion> conversions() {
        final Texels red = new Texels(GL11.GL_RED, UBYTE, 51);
        return Stream.of(
            new Conversion("BGRA words as RGBA", RGBA, new Texels(GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 0x01020304, 0xFF102030), new Texels(RGBA, UBYTE, 2, 3, 4, 1, 16, 32, 48, 255)),
            new Conversion("floats as bytes", RGBA8, new Texels(RGBA, FLOAT, 0, 0.2, 0.4, 1), new Texels(RGBA, UBYTE, 0, 51, 102, 255)),
            new Conversion("bytes as floats", RGBA8, new Texels(RGBA, UBYTE, 51, 102, 0, 255), new Texels(RGBA, FLOAT, 0.2, 0.4, 0, 1)),
            new Conversion("floats as half floats", GL30.GL_RGBA16F, new Texels(RGBA, FLOAT, -3, -0.25, 0.25, 2), new Texels(RGBA, GL30.GL_HALF_FLOAT, 0xC200, 0xB400, 0x3400, 0x4000)),
            new Conversion("float depth in 24 bits", GL14.GL_DEPTH_COMPONENT24, new Texels(DEPTH, FLOAT, 0.1, 0.65, 1), new Texels(DEPTH, FLOAT, 0.1, 0.65, 1)),
            new Conversion("int depth in 24 bits", GL14.GL_DEPTH_COMPONENT24, new Texels(DEPTH, GL11.GL_UNSIGNED_INT, 0x12345612, 0xFFFFFFFFL), new Texels(DEPTH, FLOAT, 0x123456 / (double) 0xFFFFFF, 1)),
            new Conversion("byte depth in 16 bits", GL14.GL_DEPTH_COMPONENT16, new Texels(DEPTH, UBYTE, 51, 255), new Texels(DEPTH, FLOAT, 0.2, 1)),
            new Conversion("depth outside of 0 to 1", GL14.GL_DEPTH_COMPONENT24, new Texels(DEPTH, FLOAT, 3, -1), new Texels(DEPTH, FLOAT, 1, 0)),
            new Conversion("R8 as RGBA", GL30.GL_R8, red, new Texels(RGBA, UBYTE, 51, 0, 0, 255)),
            new Conversion("RG8 as RGBA", GL30.GL_RG8, new Texels(GL30.GL_RG, UBYTE, 51, 102), new Texels(RGBA, UBYTE, 51, 102, 0, 255)),
            new Conversion("RGB8 as RGBA", GL11.GL_RGB8, new Texels(GL11.GL_RGB, UBYTE, 51, 102, 153), new Texels(RGBA, UBYTE, 51, 102, 153, 255)),
            new Conversion("R8 as RGBA floats", GL30.GL_R8, red, new Texels(RGBA, FLOAT, 0.2, 0, 0, 1)),
            new Conversion("words with red on top", RGBA8, new Texels(RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, 0x04030201), new Texels(RGBA, UBYTE, 4, 3, 2, 1)),
            new Conversion("RGB into RGBA8", RGBA8, new Texels(GL11.GL_RGB, UBYTE, 1, 2, 3), new Texels(RGBA, UBYTE, 1, 2, 3, 255)),
            new Conversion("BGR into RGB8", GL11.GL_RGB8, new Texels(GL12.GL_BGR, UBYTE, 1, 2, 3), new Texels(RGBA, UBYTE, 3, 2, 1, 255)),
            new Conversion("RGBA into RGB8", GL11.GL_RGB8, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(RGBA, UBYTE, 1, 2, 3, 255)),
            new Conversion("BGRA into RGB8", GL11.GL_RGB8, new Texels(GL12.GL_BGRA, UBYTE, 1, 2, 3, 4), new Texels(RGBA, UBYTE, 3, 2, 1, 255)),
            new Conversion("red into RGBA8", RGBA8, red, new Texels(RGBA, UBYTE, 51, 0, 0, 255)),
            new Conversion("RGBA into R8", GL30.GL_R8, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(RGBA, UBYTE, 1, 0, 0, 255)),
            new Conversion("RGBA into ALPHA", GL11.GL_ALPHA, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(GL11.GL_ALPHA, UBYTE, 4)),
            new Conversion("RGBA into LUMINANCE", GL11.GL_LUMINANCE, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(GL11.GL_LUMINANCE, UBYTE, 1)),
            new Conversion("RGBA into LUMINANCE_ALPHA", GL11.GL_LUMINANCE_ALPHA, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(GL11.GL_LUMINANCE_ALPHA, UBYTE, 1, 4)),
            new Conversion("RGBA into INTENSITY", GL11.GL_INTENSITY, new Texels(RGBA, UBYTE, 1, 2, 3, 4), new Texels(GL11.GL_LUMINANCE, UBYTE, 1)),
            new Conversion("5 6 5 into RGBA8", RGBA8, new Texels(GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5, 0xF81F), new Texels(RGBA, UBYTE, 255, 0, 255, 255)),
            new Conversion("RGB integers into RGBA8UI", GL30.GL_RGBA8UI, new Texels(GL30.GL_RGB_INTEGER, UBYTE, 1, 2, 3), new Texels(GL30.GL_RGBA_INTEGER, UBYTE, 1, 2, 3, 1)),
            new Conversion("byte depth", GL30.GL_DEPTH_COMPONENT32F, new Texels(DEPTH, GL11.GL_BYTE, 127), new Texels(DEPTH, FLOAT, 1)),
            new Conversion("short depth", GL30.GL_DEPTH_COMPONENT32F, new Texels(DEPTH, GL11.GL_SHORT, Short.MAX_VALUE), new Texels(DEPTH, FLOAT, 1)),
            new Conversion("int depth", GL30.GL_DEPTH_COMPONENT32F, new Texels(DEPTH, GL11.GL_INT, Integer.MAX_VALUE), new Texels(DEPTH, FLOAT, 1)),
            new Conversion("half float depth", GL30.GL_DEPTH_COMPONENT32F, new Texels(DEPTH, GL30.GL_HALF_FLOAT, 0x3800), new Texels(DEPTH, FLOAT, 0.5)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("conversions")
    void texelsAreConverted(Conversion c) {
        final Texels from = c.uploaded;
        final Texels to = c.read;
        final ByteBuffer data = Buf.elements(from.type, from.elements);
        final int texture = tex.texture(T2D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        Tex.define(T2D, 0, c.internalFormat, data.capacity() / GLTypes.pixelBytes(from.format, from.type), 1, 1, from.format, from.type, data);
        final byte[] out = Tex.level(T2D, texture, 0, to.format, to.type, to.elements.length * GLTypes.pixelBytes(GL11.GL_RED, to.type));
        for (int i = 0; i < to.elements.length; i++) assertEquals(to.elements[i], Buf.element(out, to.type, i), 1e-6, "element " + i);
    }

    static Stream<Conversion> stencils() {
        final int stencil = GL11.GL_STENCIL_INDEX;
        final Texels five = new Texels(stencil, UBYTE, 5);
        return Stream.of(
            new Conversion("bytes", GL30.GL_STENCIL_INDEX8, five, five),
            new Conversion("shorts", GL30.GL_STENCIL_INDEX8, new Texels(stencil, GL11.GL_SHORT, 0x105), five),
            new Conversion("ints", GL30.GL_STENCIL_INDEX8, new Texels(stencil, GL11.GL_UNSIGNED_INT, 0x105), five),
            new Conversion("floats", GL30.GL_STENCIL_INDEX8, new Texels(stencil, FLOAT, 5), five),
            new Conversion("half floats", GL30.GL_STENCIL_INDEX8, new Texels(stencil, GL30.GL_HALF_FLOAT, 0x4500), five));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stencils")
    void aStencilHasTheLowBitsOfItsPixel(Conversion c) {
        require(Need.GL_45);
        texelsAreConverted(c);
    }

    private static double swapped(float value) {
        return Float.intBitsToFloat(Integer.reverseBytes(Float.floatToRawIntBits(value)));
    }

    static Stream<Conversion> swappedConversions() {
        return Stream.of(
            new Conversion("RGBA words", RGBA8, new Texels(RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 0x04030201), new Texels(RGBA, UBYTE, 4, 3, 2, 1)),
            new Conversion("BGRA words", RGBA8, new Texels(GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 0x04030201), new Texels(RGBA, UBYTE, 2, 3, 4, 1)),
            new Conversion("floats", GL30.GL_RGBA16F, new Texels(RGBA, FLOAT, swapped(1), swapped(-2), 0, 0), new Texels(RGBA, FLOAT, 1, -2, 0, 0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("swappedConversions")
    void swappedTexelsAreConverted(Conversion c) {
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_TRUE);
        texelsAreConverted(c);
    }

    static Stream<Arguments> legacyFormats() {
        final int alpha = GL11.GL_ALPHA;
        final int luminance = GL11.GL_LUMINANCE;
        final int both = GL11.GL_LUMINANCE_ALPHA;
        return Stream.of(
            Arguments.of("ALPHA", alpha, alpha, rgba(255, 255, 255, 51)), Arguments.of("ALPHA8", GL11.GL_ALPHA8, alpha, rgba(255, 255, 255, 51)),
            Arguments.of("LUMINANCE", luminance, luminance, rgba(51, 51, 51, 255)), Arguments.of("LUMINANCE8", GL11.GL_LUMINANCE8, luminance, rgba(51, 51, 51, 255)),
            Arguments.of("LUMINANCE_ALPHA", both, both, rgba(51, 51, 51, 102)), Arguments.of("LUMINANCE8_ALPHA8", GL11.GL_LUMINANCE8_ALPHA8, both, rgba(51, 51, 51, 102)),
            Arguments.of("INTENSITY", GL11.GL_INTENSITY, luminance, rgba(51, 51, 51, 51)), Arguments.of("INTENSITY8", GL11.GL_INTENSITY8, luminance, rgba(51, 51, 51, 51)),
            Arguments.of("RGBA8 from two", RGBA8, both, rgba(51, 51, 51, 102)), Arguments.of("RGB8 from luminance", GL11.GL_RGB8, luminance, rgba(51, 51, 51, 255)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyFormats")
    void aLegacyFormatHasItsChannels(String name, int internalFormat, int format, int color) {
        final byte[] texels = format == GL11.GL_LUMINANCE_ALPHA ? new byte[] {51, 102} : new byte[] {51};
        final int texture = tex.texture(T2D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        Tex.define(T2D, 0, internalFormat, 1, 1, 1, format, UBYTE, Buf.direct(texels));
        final float[] sampled = draw.fetch(1, "uniform sampler2D tex;", "texture(tex, vec2(0.5))");
        for (int i = 0; i < 4; i++) assertEquals((color >>> i * 8 & 0xFF) / 255f, sampled[i], 0.002f, "sampled channel " + i);
        assertArrayEquals(texels, Tex.level(T2D, texture, 0, internalFormat == GL11.GL_INTENSITY8 ? GL11.GL_RED : format, UBYTE, texels.length), "read back");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"UNSIGNED_INT_24_8", "FLOAT_32_UNSIGNED_INT_24_8_REV", "FLOAT_32_UNSIGNED_INT_24_8_REV with swapped bytes"})
    void depthAndStencilGoToTheirAspects(String type) {
        final boolean swapped = type.endsWith("swapped bytes");
        final int[] words = type.startsWith("FLOAT") ? new int[] {Float.floatToRawIntBits(1f), 7, Float.floatToRawIntBits(0.25f), 9} : new int[] {0xFFFFFF07, 0x40000009};
        if (swapped) {
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_TRUE);
            for (int i = 0; i < 4; i++) words[i] = Integer.reverseBytes(words[i]);
        }
        final int texture = type.startsWith("FLOAT")
            ? tex.texture(GL30.GL_DEPTH32F_STENCIL8, 2, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, words)
            : tex.texture(GL30.GL_DEPTH24_STENCIL8, 2, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, words);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_FALSE);
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(RGBA8, 2, 1));
        Tex.attach(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, texture);
        assertArrayEquals(new float[] {1f, 0.25f}, Tex.readDepth(0, 0, 2, 1), 1e-6f);
        assertArrayEquals(new int[] {7, 9}, Tex.readStencil(0, 0, 2, 1));
        GLSMTextures.glBindTexture(T2D, texture);
        GLSMTextures.glTexSubImage2D(T2D, 0, 1, 0, 1, 1, DEPTH, FLOAT, Buf.elements(FLOAT, 0.75));
        assertArrayEquals(new float[] {1f, 0.75f}, Tex.readDepth(0, 0, 2, 1), 1e-6f, "depth alone");
        // GL 4.6 8.5 leaves the stencil of the second texel undefined.
        assertEquals(7, Tex.readStencil(0, 0, 1, 1)[0], "the stencil beside it");
    }

    private static int numbered(int level, int size, int x, int y) {
        return (y * size + x) * 7 + level * 0x01000100 + size;
    }

    @ParameterizedTest(name = "{0}, finished between: {1}")
    @CsvSource({"0:4 1:2 2:1, false", "0:1024 1:512 2:256, false", "2:1 1:2 0:8 0:4, false", "2:1 1:2 0:8 0:4, true"})
    void levelsKeepTheirTexels(String definitions, boolean finished) {
        final int texture = tex.texture(T2D);
        Tex.maxLevel(T2D, 2);
        // Other texels in each row: a lost level may get the memory of the row before.
        final int row = definitions.hashCode();
        final int[] sizes = new int[3];
        for (String definition : definitions.split(" ")) {
            final int level = definition.charAt(0) - '0';
            final int size = sizes[level] = Integer.parseInt(definition.substring(2));
            Tex.image(T2D, level, RGBA8, size, size, RGBA, UBYTE, Tex.texels(size, size, (x, y) -> numbered(level, size, x, y) ^ row));
            if (finished) GLSMDraws.glFinish();
        }
        for (int i = 0; i < 3; i++) {
            final int level = i;
            final int size = sizes[i];
            Tex.assertTexels(size, (x, y) -> numbered(level, size, x, y) ^ row, Tex.rgbaOf(texture, i, size, size), "level " + i);
        }
    }

    enum Fill { BUFFER_DATA, SUB_DATA, MAP_WHOLE, MAP_RANGE, SUB_DATA_AFTER_MAP, COPY, PERSISTENT }

    private static void fill(boolean mapped, long offset, int... words) {
        if (!mapped) {
            GLSMBuffers.glBufferSubData(UNPACK, offset, Buf.words(words));
            return;
        }
        GLSMBuffers.glMapBufferRange(UNPACK, offset, words.length * 4L, GL30.GL_MAP_WRITE_BIT).put(Buf.words(words));
        GLSMBuffers.glUnmapBuffer(UNPACK);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Fill.class)
    void aPixelBufferIsReadAsItWasFilled(Fill fill) {
        if (fill == Fill.PERSISTENT) require(Need.BUFFER_STORAGE);
        final int[] texels = {RED, 0, GREEN, 0, BLUE};
        final int persistent = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        final int buffer = fill == Fill.PERSISTENT ? buf.gen() : buf.empty(20L);
        if (fill == Fill.COPY) Buf.copy(buf.filled(Buf.words(texels)), 0L, buffer, 0L, 20L);
        GLSMBuffers.glBindBuffer(UNPACK, buffer);
        switch (fill) {
            case BUFFER_DATA -> GLSMBuffers.glBufferData(UNPACK, Buf.words(texels), GL15.GL_STREAM_DRAW);
            case SUB_DATA, MAP_RANGE -> {
                fill(fill == Fill.MAP_RANGE, 0L, RED);
                fill(fill == Fill.MAP_RANGE, 8L, GREEN, 0, BLUE);
            }
            case MAP_WHOLE -> fill(true, 0L, texels);
            case SUB_DATA_AFTER_MAP -> {
                fill(true, 0L, new int[5]);
                fill(false, 0L, texels);
            }
            case PERSISTENT -> {
                GLSMBuffers.glBufferStorage(UNPACK, 20L, persistent);
                GLSMBuffers.glMapBufferRange(UNPACK, 0L, 20L, persistent).put(Buf.words(texels));
            }
        }
        final int first = tex.texture(T2D);
        GLSMTextures.glTexImage2D(T2D, 0, RGBA8, 2, 1, 0, RGBA, UBYTE, 0L);
        GLSMTextures.glTexSubImage2D(T2D, 0, 1, 0, 1, 1, RGBA, UBYTE, 8L);
        final int second = tex.texture(T2D);
        GLSMTextures.glTexImage2D(T2D, 0, RGBA8, 1, 1, 0, RGBA, UBYTE, 16L);
        if (fill == Fill.PERSISTENT) GLSMBuffers.glUnmapBuffer(UNPACK);
        GLSMBuffers.glBindBuffer(UNPACK, 0);
        assertArrayEquals(new int[] {RED, GREEN}, Tex.rgbaOf(first, 0, 2, 1));
        assertArrayEquals(new int[] {BLUE}, Tex.rgbaOf(second, 0, 1, 1));
    }

    @ParameterizedTest(name = "whole: {0}, strided: {1}, executed: {2}")
    @CsvSource({"false, true, false", "true, true, false", "false, false, false", "true, false, false", "false, true, true"})
    void aDisplayListUploadsWithTheStateItRecorded(boolean whole, boolean strided, boolean executed) {
        final int[] zeros = new int[64];
        final int[] box = {0, 0, 0, 4, 4, 1};
        final Tex.Texel tight = (x, y) -> texel((y * 4 + x) % 8, (y * 4 + x) / 8);
        final Tex.Texel skipped = (x, y) -> texel(x + 2, y + 1);
        final int texture = tex.black(RGBA8, 4, 4);
        final int list = GLSMDraws.glGenLists(1);
        if (strided) unpack(8, 0, 2, 1, 0);
        GLSMDraws.glNewList(list, executed ? GL11.GL_COMPILE_AND_EXECUTE : GL11.GL_COMPILE);
        upload(T2D, 0, whole, box, RGBA, Buf.words(Tex.texels(8, 8, Tex::texel)), 0L);
        if (strided) unpack(0, 0, 0, 0, 0);
        else unpack(8, 0, 2, 1, 0);
        GLSMDraws.glEndList();
        Tex.assertTexels(4, executed ? skipped : (x, y) -> 0, Tex.rgbaOf(texture, 0, 4, 4), "after compiling");
        GLSMTextures.glBindTexture(T2D, texture);
        upload(T2D, 0, false, box, RGBA, Buf.words(zeros), 0L);
        GLSMDraws.glCallList(list);
        Tex.assertTexels(4, strided ? skipped : tight, Tex.rgbaOf(texture, 0, 4, 4), "after the call");
        GLSMTextures.glBindTexture(T2D, texture);
        upload(T2D, 0, false, box, RGBA, Buf.words(Tex.texels(8, 8, Tex::texel)), 0L);
        Tex.assertTexels(4, strided ? tight : skipped, Tex.rgbaOf(texture, 0, 4, 4), "with the state outside of the list");
        GLSMDraws.glDeleteLists(list, 1);
    }

    @Test
    void stagedBandsReachTheirLevelAfterAClear() {
        final int texture = tex.black(RGBA8, 64, 64);
        Tex.maxLevel(T2D, 1);
        Tex.image(T2D, 1, RGBA8, 32, 32, RGBA, UBYTE, new int[32 * 32]);
        tex.draws(texture);
        Tex.clear(RED);
        for (int row = 1; row < 7; row++) {
            final int level = row / 4;
            final int size = 64 >> level;
            final int first = (row % 4 + level) * size / 4;
            final TextureStaging staging = GLSMTextures.beginTextureStaging(level, 0, first, size, size / 4);
            final ByteBuffer texels = staging.buffer().order(ByteOrder.nativeOrder());
            for (int i = 0; i < size * size / 4; i++) {
                final int texel = numbered(level, size, i % size, first + i / size);
                texels.putInt(i * 4, staging.bgra() ? texel & 0xFF00FF00 | (texel & 0xFF) << 16 | texel >>> 16 & 0xFF : texel);
            }
            assertTrue(GLSMTextures.commitTextureStaging(staging));
        }
        for (int i = 0; i < 2; i++) {
            final int level = i;
            final int size = 64 >> i;
            Tex.assertTexels(size, (x, y) -> y < size / 4 ? level == 0 ? RED : 0 : numbered(level, size, x, y), Tex.rgbaOf(texture, i, size, size), "level " + i);
        }
        GLSMTextures.trimTextureStaging();
    }

    @ParameterizedTest(name = "attached: {0}")
    @ValueSource(booleans = {false, true})
    void aLargeUploadLandsAfterASmallOne(boolean attached) {
        final int width = 4096;
        final int height = 4100;
        final int texture = tex.texture(RGBA8, width, height, RGBA, UBYTE);
        if (attached) tex.draws(texture);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 16, 16, RGBA, UBYTE, Buf.words(new int[256]));
        final ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        for (int i = 0; i < width * height; i++) pixels.putInt(i * 4, i * 31 + 1);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, width, height, RGBA, UBYTE, pixels);
        final ByteBuffer out = BufferUtils.createByteBuffer(width * height * 4);
        GLSMTextures.glGetTexImage(T2D, 0, RGBA, UBYTE, out);
        for (int i = 0; i < width * height; i++) {
            if (out.getInt(i * 4) != i * 31 + 1) assertEquals(i * 31 + 1, out.getInt(i * 4), "column " + i % width + " of row " + i / width);
        }
    }

    @Test
    void theDefaultTexturesAreApartFromEachOtherAndFromNames() {
        final int named = tex.filled(RGBA8, 2, 1, RED, RED);
        GLSMTextures.glBindTexture(T2D, 0);
        GLSMTextures.glBindTexture(T1D, 0);
        GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        try {
            Tex.image(T2D, 0, RGBA8, 2, 1, RGBA, UBYTE, GREEN, GREEN);
            Tex.define(T1D, 0, RGBA8, 2, 1, 1, RGBA, UBYTE, Buf.words(BLUE, BLUE));
            GLSMTextures.glTexSubImage2D(T2D, 0, 1, 0, 1, 1, RGBA, UBYTE, Buf.words(WHITE));
            assertArrayEquals(new int[] {GREEN, WHITE}, Tex.rgbaOf(0, 0, 2, 1), "2D");
            assertArrayEquals(new int[] {BLUE, BLUE}, draw.texels(T1D, 0, 0, 2, 1, 1), "1D");
            assertArrayEquals(new int[] {RED, RED}, Tex.rgbaOf(named, 0, 2, 1), "named");
            assertArrayEquals(new float[] {0, 1, 0, 1, 1, 1, 1, 1}, draw.fetch(2, "uniform sampler2D tex;", "texelFetch(tex, ivec2(i, 0), 0)"), "sampled");
        } finally {
            GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR);
            Tex.image(T2D, 0, RGBA8, 0, 0, RGBA, UBYTE);
            Tex.define(T1D, 0, RGBA8, 0, 1, 1, RGBA, UBYTE, null);
        }
    }

    @Test
    void aNameIsATextureFromItsFirstBindUntilItsDelete() {
        final int name = GLSMTextures.glGenTextures();
        assertFalse(GLSMTextures.glIsTexture(name), "generated");
        GLSMTextures.glBindTexture(T2D, name);
        assertTrue(GLSMTextures.glIsTexture(name), "bound");
        GLSMTextures.glDeleteTextures(name);
        assertFalse(GLSMTextures.glIsTexture(name), "deleted");
        if (!backend().has(Need.GL_45)) return;
        final int created = GLSMTextures.glCreateTextures(T3D);
        assertTrue(GLSMTextures.glIsTexture(created), "created");
        GLSMTextures.glDeleteTextures(created);
        GlState.assertError(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glCreateTextures(GL11.GL_BLEND), "an unknown target");
    }

    enum Change { SAME_SIZE, SUB_IMAGE, FROM_PIXEL_BUFFER, NEW_SIZE, NEW_LEVEL, IMAGE_UNIT, DELETE }

    private static int[] solid(int size, int color) {
        return Tex.texels(size, size, (x, y) -> color);
    }

    @ParameterizedTest(name = "{0}, {1} wide")
    @CsvSource({"SAME_SIZE, 16", "SUB_IMAGE, 16", "SUB_IMAGE, 512", "FROM_PIXEL_BUFFER, 16", "NEW_SIZE, 16", "NEW_LEVEL, 16", "IMAGE_UNIT, 16", "DELETE, 16"})
    void earlierReadersKeepTheirTexels(Change change, int size) {
        if (change == Change.IMAGE_UNIT) require(Need.GL_43);
        final int program = programs.link(Draw.COVER_VS, "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texture(tex, vec2(0.5)); }\n");
        final Draw.Target target = draw.target(RGBA8, 2, 1);
        final int texture = tex.filled(RGBA8, size, size, solid(size, RED));
        final int green = buf.filled(Buf.words(solid(size, GREEN)));
        final int before = buf.empty(size * size * 4L);
        GLSMDraws.glFinish();

        GLSMRasterizer.glViewport(0, 0, 1, 1);
        draw.cover(program);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, before);
        GLSMTextures.glGetTexImage(T2D, 0, RGBA, UBYTE, 0L);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        switch (change) {
            case SAME_SIZE -> Tex.image(T2D, 0, RGBA8, size, size, RGBA, UBYTE, solid(size, GREEN));
            case SUB_IMAGE -> GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, size, size, RGBA, UBYTE, Buf.words(solid(size, GREEN)));
            case FROM_PIXEL_BUFFER -> {
                GLSMBuffers.glBindBuffer(UNPACK, green);
                GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, size, size, RGBA, UBYTE, 0L);
                GLSMBuffers.glBindBuffer(UNPACK, 0);
            }
            case NEW_SIZE -> Tex.image(T2D, 0, RGBA8, size * 2, size * 2, RGBA, UBYTE, solid(size * 2, GREEN));
            case NEW_LEVEL -> {
                Tex.image(T2D, 1, RGBA8, size / 2, size / 2, RGBA, UBYTE, solid(size / 2, BLUE));
                Tex.image(T2D, 0, RGBA8, size, size, RGBA, UBYTE, solid(size, GREEN));
            }
            case IMAGE_UNIT -> GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_READ_WRITE, RGBA8);
            case DELETE -> GLSMTextures.glDeleteTextures(texture);
        }
        if (change == Change.DELETE) tex.filled(RGBA8, size, size, solid(size, GREEN));
        GLSMRasterizer.glViewport(1, 0, 1, 1);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertArrayEquals(new int[] {RED, change == Change.IMAGE_UNIT ? RED : GREEN}, target.read(), "the draws before and after");
        Tex.assertAll(RED, Buf.ints(before, size * size), "the read before");
        if (change == Change.NEW_LEVEL) Tex.assertAll(BLUE, Tex.rgbaOf(texture, 1, size / 2, size / 2), "level 1");
    }

    static Stream<Arguments> integerFormats() {
        return Stream.of(
            Arguments.of("R16UI", GL30.GL_R16UI, GL11.GL_UNSIGNED_SHORT, "usampler3D", 40000), Arguments.of("R32I", GL30.GL_R32I, GL11.GL_INT, "isampler3D", -70000),
            Arguments.of("R8UI", GL30.GL_R8UI, UBYTE, "usampler3D", 200));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("integerFormats")
    void anIntegerIsReadExactly(String name, int internalFormat, int type, String sampler, int base) {
        final double[] texels = new double[8];
        for (int i = 0; i < 8; i++) texels[i] = base + i;
        tex.texture(T3D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        Tex.define(T3D, 0, internalFormat, 2, 2, 2, GL30.GL_RED_INTEGER, type, Buf.elements(type, texels));
        final float[] out = draw.fetch(8, "uniform " + sampler + " tex;", "vec4(texelFetch(tex, ivec3(i & 1, i >> 1 & 1, i >> 2), 0).r, texture(tex, (vec3(i & 1, i >> 1 & 1, i >> 2) + 0.5) / 2.0).r, 0, 1)");
        for (int i = 0; i < 8; i++) assertArrayEquals(new float[] {base + i, base + i}, Arrays.copyOfRange(out, i * 4, i * 4 + 2), "texel " + i);
    }

    @Test
    void aLinearFilterMakesAnIntegerTextureIncomplete() {
        tex.texture(GL30.GL_RGBA8UI, 1, 1, GL30.GL_RGBA_INTEGER, UBYTE, rgba(10, 20, 30, 40));
        assertArrayEquals(new float[] {10, 20, 30, 40}, draw.fetch(1, "uniform usampler2D tex;", "vec4(texture(tex, vec2(0.5)))"), "NEAREST");
        GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        assertArrayEquals(new float[] {0, 0, 0, 1}, draw.fetch(1, "uniform usampler2D tex;", "vec4(texture(tex, vec2(0.5)))"), "LINEAR");
    }

    private static final int RW = 5;
    private static final int RH = 3;

    private static int rectangle(int x, int y) {
        return rgba(x * 40, y * 80, 7, 255);
    }

    private static Arguments rectangle(String name, int width, int height, String expression, Tex.Texel expected, Consumer<TextureSuite> setUp) {
        return Arguments.of(name, width, height, expression, expected, setUp);
    }

    static Stream<Arguments> rectangles() {
        final Consumer<TextureSuite> nothing = s -> {};
        return Stream.of(
            rectangle("texture", RW, RH, "texture(tex, p + 0.5)", TextureSuite::rectangle, nothing),
            rectangle("outside", 9, 7, "texture(tex, p - 1.5)", (x, y) -> rectangle(Math.max(0, Math.min(4, x - 2)), Math.max(0, Math.min(2, y - 2))), nothing),
            rectangle("LINEAR", 4, 2, "texture(tex, p + 1.0)", (x, y) -> rgba(x * 40 + 20, y * 80 + 40, 7, 255), s -> {
                GLSMTextures.glTexParameteri(RECT, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GLSMTextures.glTexParameteri(RECT, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            }),
            rectangle("border", RW, 5, "texture(tex, p + vec2(0.5, -0.5))", (x, y) -> y == 0 || y == 4 ? 0 : rectangle(x, y - 1), s -> GLSMTextures.glTexParameteri(RECT, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER)),
            rectangle("textureOffset", RW, RH, "textureOffset(tex, p + 0.5, ivec2(2, -1))", (x, y) -> rectangle(Math.min(x + 2, 4), Math.max(y - 1, 0)), nothing),
            rectangle("textureGather", 4, 2, "textureGather(tex, p + 1.0)", (x, y) -> rgba(x * 40, x * 40 + 40, x * 40 + 40, x * 40), nothing),
            rectangle("textureGather of green", 4, 2, "textureGather(tex, p + 1.0, 1)", (x, y) -> rgba(y * 80 + 80, y * 80 + 80, y * 80, y * 80), nothing),
            rectangle("textureGatherOffset", 3, 2, "textureGatherOffset(tex, p + 1.0, ivec2(1, 0))", (x, y) -> rgba(x * 40 + 40, x * 40 + 80, x * 40 + 80, x * 40 + 40), nothing),
            rectangle("storage", RW, RH, "texelFetch(tex, ivec2(p))", TextureSuite::rectangle, s -> {
                require(Need.GL_43);
                s.tex.texture(RECT);
                GLSMTextures.glTexStorage2D(RECT, 1, RGBA8, RW, RH);
                GLSMTextures.glTexSubImage2D(RECT, 0, 0, 0, RW, RH, RGBA, UBYTE, Buf.words(Tex.texels(RW, RH, TextureSuite::rectangle)));
            }),
            rectangle("shadow", RW, RH, "vec4(texture(tex, vec3(p + 0.5, 0.5)))", (x, y) -> y * 5 + x >= 8 ? WHITE : 0, s -> {
                final double[] depths = new double[15];
                for (int i = 0; i < 15; i++) depths[i] = i / 15.0;
                Tex.define(RECT, 0, GL30.GL_DEPTH_COMPONENT32F, RW, RH, 1, DEPTH, FLOAT, Buf.elements(FLOAT, depths));
                GLSMTextures.glTexParameteri(RECT, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
                GLSMTextures.glTexParameteri(RECT, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rectangles")
    void aRectangleIsAddressedInTexels(String name, int width, int height, String expression, Tex.Texel expected, Consumer<TextureSuite> setUp) {
        final int texture = tex.texture(RECT);
        Tex.image(RECT, 0, RGBA8, RW, RH, RGBA, UBYTE, Tex.texels(RW, RH, TextureSuite::rectangle));
        if (name.equals("texture")) assertArrayEquals(Tex.texels(RW, RH, TextureSuite::rectangle), draw.texels(RECT, texture, 0, RW, RH, 1), "glGetTexImage");
        GLSMTextures.glBindTexture(RECT, texture);
        setUp.accept(this);
        final float[] out = draw.fetch(width * height, "#version 400 core\nuniform sampler2DRect" + (name.equals("shadow") ? "Shadow" : "") + " tex;\n#define p vec2(i % " + width + ", i / " + width + ")", expression);
        GLSMTextures.glBindTexture(RECT, 0);
        final int[] texels = new int[width * height];
        for (int i = 0; i < out.length; i++) texels[i / 4] |= Math.round(out[i] * 255) << i % 4 * 8;
        Tex.assertTexels(width, expected, texels, name);
    }

    private int bufferTexture(int unit, int internalFormat, int buffer) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        final int texture = tex.gen();
        GLSMTextures.glBindTexture(TB, texture);
        GLSMTextures.glTexBuffer(TB, internalFormat, buffer);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        return texture;
    }

    static Stream<Arguments> wordFormats() {
        return Stream.of(
            Arguments.of("R32UI", GL30.GL_R32UI, "usamplerBuffer", GL11.GL_INT, "70000 3", "70000 0 0 1 3 0 0 1"), Arguments.of("RGBA32UI", GL30.GL_RGBA32UI, "usamplerBuffer", GL11.GL_INT, "1 2 3 4 70000 6 7 8", "1 2 3 4 70000 6 7 8"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wordFormats")
    void aBufferIsReadInWords(String name, int internalFormat, String sampler, int type, String elements, String expected) {
        aBufferIsReadInItsFormat(name, internalFormat, sampler, type, elements, expected);
    }

    static Stream<Arguments> bufferFormats() {
        return Stream.of(
            Arguments.of("R8", GL30.GL_R8, "samplerBuffer", UBYTE, "51 255", "0.2 0 0 1 1 0 0 1"), Arguments.of("RG16", GL30.GL_RG16, "samplerBuffer", GL11.GL_UNSIGNED_SHORT, "13107 0 65535 26214", "0.2 0 0 1 1 0.4 0 1"),
            Arguments.of("RGBA8", RGBA8, "samplerBuffer", UBYTE, "0 51 102 153 204 255 0 51", "0 0.2 0.4 0.6 0.8 1 0 0.2"),
            Arguments.of("RGBA16F", GL30.GL_RGBA16F, "samplerBuffer", GL30.GL_HALF_FLOAT, "15360 49152 14336 17408 0 15360 16384 16896", "1 -2 0.5 4 0 1 2 3"),
            Arguments.of("RGB32F", GL30.GL_RGB32F, "samplerBuffer", FLOAT, "1 2 3 4 5 6", "1 2 3 1 4 5 6 1"),
            Arguments.of("R32F", GL30.GL_R32F, "samplerBuffer", FLOAT, "-7.5 1024", "-7.5 0 0 1 1024 0 0 1"), Arguments.of("R32I", GL30.GL_R32I, "isamplerBuffer", GL11.GL_INT, "-70000 5", "-70000 0 0 1 5 0 0 1"),
            Arguments.of("RG8I", GL30.GL_RG8I, "isamplerBuffer", GL11.GL_BYTE, "-128 127 -1 1", "-128 127 0 1 -1 1 0 1"), Arguments.of("R16UI", GL30.GL_R16UI, "usamplerBuffer", GL11.GL_UNSIGNED_SHORT, "40000 3", "40000 0 0 1 3 0 0 1"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bufferFormats")
    void aBufferIsReadInItsFormat(String name, int internalFormat, String sampler, int type, String elements, String expected) {
        bufferTexture(0, internalFormat, buf.filled(Buf.elements(type, Buf.numbers(elements))));
        final float[] out = draw.fetch(2, "uniform " + sampler + " tex;", "vec4(texelFetch(tex, i))");
        for (int i = 0; i < 8; i++) assertEquals(Buf.numbers(expected)[i], out[i], 1e-6, "component " + i);
    }

    private static int[] parameters(int target, int level, int... names) {
        return Arrays.stream(names).map(name -> GLSMTextures.glGetTexLevelParameteri(target, level, name)).toArray();
    }

    private static int firstTexel() {
        return Math.max(GLSMQueries.glGetInteger(GL43.GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT), 16) / 4;
    }

    @Test
    void aBufferTextureAnswersForItsRange() {
        require(Need.GL_43);
        final int first = firstTexel();
        final int buffer = buf.empty(first * 4L + 32L);
        bufferTexture(0, GL30.GL_RG32UI, buffer);
        final int[] names = {GL11.GL_TEXTURE_WIDTH, GL11.GL_TEXTURE_HEIGHT, GL43.GL_TEXTURE_BUFFER_OFFSET, GL43.GL_TEXTURE_BUFFER_SIZE, GL11.GL_TEXTURE_RED_SIZE, GL11.GL_TEXTURE_BLUE_SIZE, GL30.GL_TEXTURE_RED_TYPE};
        final int[] whole = parameters(TB, 0, names);
        GLSMTextures.glTexBufferRange(TB, GL30.GL_R32UI, buffer, first * 4L, 14);
        final int[] range = parameters(TB, 0, names);
        GLSMTextures.glTexBufferRange(TB, GL30.GL_R32UI, 0, -1L, 0L);
        assertArrayEquals(new int[] {first / 2 + 4, 1, 0, first * 4 + 32, 32, 0, GL11.GL_UNSIGNED_INT}, whole, "the whole buffer");
        assertArrayEquals(new int[] {3, 1, first * 4, 14, 32, 0, GL11.GL_UNSIGNED_INT}, range, "a range");
    }

    @Test
    void aRangeOfABufferIsViewed() {
        require(Need.GL_43);
        final int first = firstTexel();
        final int buffer = buf.filled(Buf.words(Tex.texels(first + 8, 1, (x, y) -> 100 + x)));
        bufferTexture(0, GL30.GL_RG32UI, buffer);
        GLSMTextures.glTexBufferRange(TB, GL30.GL_R32UI, buffer, first * 4L, 14);
        assertArrayEquals(new float[] {100 + first, 3, 0, 1, 101 + first, 3, 0, 1, 102 + first, 3, 0, 1}, draw.fetch(3, "uniform usamplerBuffer tex;", "vec4(texelFetch(tex, i).r, textureSize(tex), 0, 1)"));
        GLSMBuffers.glBindBuffer(TB, buffer);
        GLSMBuffers.glBufferData(TB, first * 4L + 4L, GL15.GL_STATIC_DRAW);
        assertArrayEquals(new float[] {1, 0, 0, 1}, draw.fetch(1, "uniform usamplerBuffer tex;", "vec4(textureSize(tex), 0, 0, 1)"), "after the buffer shrank");
        GLSMTextures.glTexBufferRange(TB, GL30.GL_R32UI, 0, -1L, 0L);
    }

    enum Write { NOTHING, SUB_DATA, MAP, SAME_SIZE, GROW, SHRINK, DELETE }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"NOTHING, 1 2", "SUB_DATA, 1 20", "MAP, 1 20", "SAME_SIZE, 5 6", "GROW, 5 6 7", "SHRINK, 9", "DELETE, 1 2"})
    void theNextDrawReadsTheChangedBuffer(Write write, String expected) {
        final int[] data = Arrays.stream(expected.split(" ")).mapToInt(Integer::parseInt).toArray();
        final int program = programs.link(Draw.COVER_VS, "uniform usamplerBuffer tex;\nout vec4 color;\nvoid main() { int i = int(gl_FragCoord.x); color = vec4(texelFetch(tex, i < 2 ? i : i - 2).r, 0, 0, 1); }\n");
        for (boolean nextFrame : new boolean[] {false, true}) {
            final int buffer = buf.filled(Buf.words(1, 2));
            bufferTexture(0, GL30.GL_R32UI, buffer);
            tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(GL30.GL_RGBA32F, 5, 1));
            GLSMRasterizer.glViewport(0, 0, 5, 1);
            Tex.scissor(0, 0, 2, 1);
            draw.cover(program);
            if (nextFrame) backend().nextFrame();
            GLSMBuffers.glBindBuffer(TB, buffer);
            switch (write) {
                case NOTHING -> {}
                case SUB_DATA -> GLSMBuffers.glBufferSubData(TB, 4L, Buf.words(20));
                case MAP -> {
                    GLSMBuffers.glMapBufferRange(TB, 4L, 4L, GL30.GL_MAP_WRITE_BIT).put(Buf.words(20));
                    GLSMBuffers.glUnmapBuffer(TB);
                }
                case DELETE -> GLSMBuffers.glDeleteBuffers(buffer);
                default -> GLSMBuffers.glBufferData(TB, Buf.words(data), GL15.GL_STATIC_DRAW);
            }
            Tex.scissor(2, 0, data.length, 1);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            final float[] out = Tex.readFloats(0, 0, 2 + data.length, 1);
            for (int i = 0; i < 2 + data.length; i++) assertEquals(i < 2 ? i + 1 : data[i - 2], out[i * 4], "element " + i + ", in the next frame: " + nextFrame);
        }
    }

    @Test
    void bufferTexturesAndImagesShareAProgram() {
        bufferTexture(0, GL30.GL_R32UI, buf.filled(Buf.words(1, 2)));
        bufferTexture(2, GL30.GL_R32UI, buf.filled(Buf.words(5, 6)));
        final int image = tex.texture(GL30.GL_RGBA32F, 1, 1, RGBA, FLOAT, Float.floatToRawIntBits(9f), 0, 0, 0);
        final int program = programs.link(Draw.COVER_VS, "uniform usamplerBuffer a;\nuniform sampler2D b;\nuniform usamplerBuffer c;\nout vec4 color;\n"
            + "void main() { int i = int(gl_FragCoord.x); color = vec4(texelFetch(a, i).r, texelFetch(b, ivec2(0), 0).r, texelFetch(c, i).r, 1); }\n");
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(Programs.location(program, "c"), 2);
        GLSMPrograms.glUniform1i(Programs.location(program, "b"), 1);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(T2D, image);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(GL30.GL_RGBA32F, 2, 1));
        GLSMRasterizer.glViewport(0, 0, 2, 1);
        draw.cover(program);
        assertArrayEquals(new float[] {1, 9, 5, 1, 2, 9, 6, 1}, Tex.readFloats(0, 0, 2, 1));
    }

    private static int[] proxy(int target, int level, int width, int height, int depth) {
        if (target == GL11.GL_PROXY_TEXTURE_2D) GLSMTextures.glTexImage2D(target, level, RGBA8, width, height, 0, RGBA, UBYTE, (ByteBuffer) null);
        else GLSMTextures.glTexImage3D(target, level, RGBA8, width, height, depth, 0, RGBA, UBYTE, (ByteBuffer) null);
        return parameters(target, level, GL11.GL_TEXTURE_WIDTH, GL11.GL_TEXTURE_HEIGHT, GL12.GL_TEXTURE_DEPTH);
    }

    @Test
    void aProxyAnswersWhatWouldFit() {
        final int limit = GLSMQueries.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        final int texture = tex.filled(RGBA8, 2, 1, RED, BLUE);
        int found = 0;
        for (int size = 16384; size > 0 && found == 0; size >>= 1) found = proxy(GL11.GL_PROXY_TEXTURE_2D, 0, size, size, 1)[0];
        assertEquals(Math.min(16384, limit), found);
        assertEquals(2, GLSMTextures.glGetTexLevelParameteri(T2D, 0, GL11.GL_TEXTURE_WIDTH), "width of the bound texture");
        assertArrayEquals(new float[] {1, 0, 0, 1, 0, 0, 1, 1}, draw.fetch(2, "uniform sampler2D tex;", "texelFetch(tex, ivec2(i, 0), 0)"), "the bound texture");
        assertArrayEquals(new int[] {RED, BLUE}, Tex.rgbaOf(texture, 0, 2, 1));
        assertArrayEquals(new int[] {0, 0, 0}, proxy(GL11.GL_PROXY_TEXTURE_2D, 0, limit * 2, 4, 1), "too wide");
        assertEquals(limit / 2, proxy(GL11.GL_PROXY_TEXTURE_2D, 1, limit / 2, 4, 1)[0], "the largest level 1");
        assertEquals(0, proxy(GL11.GL_PROXY_TEXTURE_2D, 1, limit, 4, 1)[0], "level 1 of the size of level 0");
        for (int target : new int[] {GL12.GL_PROXY_TEXTURE_3D, GL30.GL_PROXY_TEXTURE_2D_ARRAY}) {
            final int images = GLSMQueries.glGetInteger(target == GL12.GL_PROXY_TEXTURE_3D ? GL12.GL_MAX_3D_TEXTURE_SIZE : GL30.GL_MAX_ARRAY_TEXTURE_LAYERS);
            assertArrayEquals(new int[] {4, 2, 3}, proxy(target, 0, 4, 2, 3), "images that fit");
            assertArrayEquals(new int[] {0, 0, 0}, proxy(target, 0, 4, 2, images + 1), "too many images");
        }
    }

    private static Arguments error(String name, int expected, Consumer<TextureSuite> call) {
        return Arguments.of(name, expected, call);
    }

    private void uploadFrom(int bytes, int format, int type, long offset) {
        GLSMBuffers.glBindBuffer(UNPACK, buf.empty(bytes));
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 2, 1, format, type, offset);
    }

    private static void part(int target, int x, int width) {
        GLSMTextures.glTexSubImage2D(target, 0, x, 0, width, 1, RGBA, UBYTE, Buf.words(1, 2, 3, 4));
    }

    static Stream<Arguments> errors() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        final int r32f = GL30.GL_R32F;
        return Stream.of(
            error("a part of an undefined level", operation, s -> {
                s.tex.texture(T2D);
                part(T2D, 0, 1);
            }),
            error("a part past the edge", value, s -> part(T2D, 1, 2)),
            error("a part far past the edge", value, s -> part(T2D, Integer.MAX_VALUE, 1)),
            error("a part before the edge", value, s -> part(T2D, -1, 1)),
            error("a slice past the last", value, s -> {
                s.tex.texture(T3D);
                Tex.image3D(T3D, RGBA8, 1, 1, 2, RGBA, UBYTE);
                GLSMTextures.glTexSubImage3D(T3D, 0, 0, 0, 2, 1, 1, 1, RGBA, UBYTE, Buf.words(1));
            }),
            error("a part of a multisampled texture", enumeration, s -> part(GL32.GL_TEXTURE_2D_MULTISAMPLE, 0, 1)),
            error("an unknown internal format in 1D", value, s -> Tex.define(T1D, 0, 0xDEAD, 2, 1, 1, RGBA, UBYTE, null)),
            error("an unknown internal format in 2D", value, s -> Tex.define(T2D, 0, 0xDEAD, 2, 1, 1, RGBA, UBYTE, null)),
            error("an unknown internal format in 3D", value, s -> Tex.define(T3D, 0, 0xDEAD, 2, 1, 1, RGBA, UBYTE, null)),
            error("an unknown internal format of a proxy", value, s -> Tex.define(GL11.GL_PROXY_TEXTURE_2D, 0, 0xDEAD, 4, 4, 1, RGBA, UBYTE, null)),
            error("an unknown pixel store name", enumeration, s -> GLSMTextures.glPixelStorei(GL11.GL_BLEND, 1)),
            error("past the end of the pixel buffer", operation, s -> s.uploadFrom(4, RGBA, UBYTE, 0L)),
            error("between two elements of the pixel buffer", operation, s -> s.uploadFrom(16, GL11.GL_RED, FLOAT, 2L)),
            error("a buffer for another target", enumeration, s -> GLSMTextures.glTexBuffer(RECT, r32f, 999999)),
            error("a buffer name that was never made", operation, s -> GLSMTextures.glTexBuffer(TB, r32f, 999999)),
            error("a buffer name without an object", operation, s -> GLSMTextures.glTexBuffer(TB, r32f, s.buf.gen())),
            error("a buffer texture of three bytes", enumeration, s -> s.bufferTexture(0, GL11.GL_RGB8, s.buf.empty(64))),
            error("a buffer texture of an unsized format", enumeration, s -> s.bufferTexture(0, RGBA, s.buf.empty(64))),
            error("a buffer texture of depth", enumeration, s -> s.bufferTexture(0, GL30.GL_DEPTH_COMPONENT32F, s.buf.empty(64))),
            error("a buffer texture of an image format", enumeration, s -> s.bufferTexture(0, GL30.GL_R11F_G11F_B10F, s.buf.empty(64))),
            error("a sampler parameter of a buffer texture", enumeration, s -> GLSMTextures.glTexParameteri(TB, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)),
            error("an image of a buffer texture", enumeration, s -> Tex.define(TB, 0, RGBA8, 1, 1, 1, RGBA, UBYTE, null)),
            error("a base level of a rectangle", operation, s -> GLSMTextures.glTexParameteri(RECT, GL12.GL_TEXTURE_BASE_LEVEL, 1)),
            error("a second level of a rectangle", value, s -> Tex.define(RECT, 1, RGBA8, 4, 4, 1, RGBA, UBYTE, null)),
            error("a negative level", value, s -> Tex.define(T2D, -1, RGBA8, 1, 1, 1, RGBA, UBYTE, null)),
            error("a level past the limit", value, s -> Tex.define(T2D, 31, RGBA8, 1, 1, 1, RGBA, UBYTE, null)),
            error("a border", value, s -> GLSMTextures.glTexImage2D(T2D, 0, RGBA8, 3, 3, 1, RGBA, UBYTE, (ByteBuffer) null)),
            error("a negative size", value, s -> Tex.define(T2D, 0, RGBA8, -1, 1, 1, RGBA, UBYTE, null)),
            error("more lines than an array has", value, s -> Tex.define(LINES, 0, RGBA8, 1, GLSMQueries.glGetInteger(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS) + 1, 1, RGBA, UBYTE, null)),
            error("a rectangle past the limit", value, s -> Tex.define(RECT, 0, RGBA8, GLSMQueries.glGetInteger(GL31.GL_MAX_RECTANGLE_TEXTURE_SIZE) + 1, 1, 1, RGBA, UBYTE, null)),
            error("a cube array of seven faces", value, s -> Tex.define(GL40.GL_TEXTURE_CUBE_MAP_ARRAY, 0, RGBA8, 4, 4, 7, RGBA, UBYTE, null)),
            error("a cube face that is not square", value, s -> Tex.define(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X, 0, RGBA8, 4, 8, 1, RGBA, UBYTE, null)),
            error("a cube map without a face", enumeration, s -> Tex.define(GL13.GL_TEXTURE_CUBE_MAP, 0, RGBA8, 4, 4, 1, RGBA, UBYTE, null)),
            error("an unknown pixel format", enumeration, s -> Tex.define(T2D, 0, RGBA8, 2, 1, 1, 0xDEAD, UBYTE, null)),
            error("a packed type of three channels for one", operation, s -> Tex.define(T2D, 0, RGBA8, 2, 1, 1, GL11.GL_RED, GL12.GL_UNSIGNED_SHORT_5_6_5, null)),
            error("depth pixels for a color texture", operation, s -> Tex.define(T2D, 0, RGBA8, 2, 1, 1, DEPTH, FLOAT, null)),
            error("stencil pixels for depth with stencil", operation, s -> Tex.define(T2D, 0, GL30.GL_DEPTH24_STENCIL8, 2, 1, 1, GL11.GL_STENCIL_INDEX, UBYTE, null)),
            error("integer pixels for a color texture", operation, s -> Tex.define(T2D, 0, RGBA8, 2, 1, 1, GL30.GL_RGBA_INTEGER, UBYTE, null)),
            error("color pixels for an integer texture", operation, s -> Tex.define(T2D, 0, GL30.GL_RGBA8UI, 2, 1, 1, RGBA, UBYTE, null)),
            error("depth in 3D", operation, s -> Tex.define(T3D, 0, GL14.GL_DEPTH_COMPONENT24, 2, 1, 1, DEPTH, FLOAT, null)),
            error("a part in an unknown format", enumeration, s -> GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 1, 1, 0xDEAD, UBYTE, Buf.words(1))),
            error("a part in depth", operation, s -> GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 1, 1, DEPTH, FLOAT, Buf.words(1))),
            error("a negative row length", value, s -> GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, -1)),
            error("a part at an offset without a pixel buffer", operation, s -> GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 1, 1, RGBA, UBYTE, 4L)),
            error("a read to an offset without a pixel buffer", operation, s -> GLSMTextures.glGetTexImage(T2D, 0, RGBA, UBYTE, 4L)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorChangesNothing(String name, int expected, Consumer<TextureSuite> call) {
        final int texture = tex.filled(RGBA8, 2, 1, RED, BLUE);
        GlState.assertError(expected, () -> call.accept(this), name);
        GLSMBuffers.glBindBuffer(UNPACK, 0);
        assertArrayEquals(new int[] {RED, BLUE}, Tex.rgbaOf(texture, 0, 2, 1));
    }

    private static Arguments range(String name, int expected, int internalFormat, int buffer, long offset, long size) {
        return error(name, expected, s -> GLSMTextures.glTexBufferRange(TB, internalFormat, buffer < 0 ? s.buf.empty(64) : buffer, offset, size));
    }

    static Stream<Arguments> errorsOf43() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        final int r32f = GL30.GL_R32F;
        return Stream.of(
            range("a negative offset", value, r32f, -1, -256, 4),
            range("no size", value, r32f, -1, 0, 0),
            range("a negative size", value, r32f, -1, 0, -4),
            range("a range past the end before its format", value, GL11.GL_RGB8, -1, 0, 65),
            range("a bad format of a good range", enumeration, GL11.GL_RGB8, -1, 0, 64),
            range("a range of an unknown buffer", operation, r32f, 999999, -1, 0),
            error("a range off the alignment", value, s -> GLSMTextures.glTexBufferRange(TB, r32f, s.buf.empty(64), 1L, 4L)),
            error("storage of an unknown format", enumeration, s -> GLSMTextures.glTexStorage2D(T2D, 1, 0xDEAD, 4, 4)),
            error("storage of an unsized format", enumeration, s -> GLSMTextures.glTexStorage2D(T2D, 1, RGBA, 1, 1)),
            error("storage without levels", value, s -> GLSMTextures.glTexStorage2D(T2D, 0, RGBA8, 4, 4)),
            error("storage without a height", value, s -> GLSMTextures.glTexStorage2D(T2D, 1, RGBA8, 4, 0)),
            error("storage with too many levels", operation, s -> GLSMTextures.glTexStorage2D(T2D, 4, RGBA8, 4, 4)),
            error("storage of texture 0", operation, s -> {
                GLSMTextures.glBindTexture(T2D, 0);
                GLSMTextures.glTexStorage2D(T2D, 1, RGBA8, 4, 4);
            }),
            error("storage of a rectangle with two levels", operation, s -> GLSMTextures.glTexStorage2D(RECT, 2, RGBA8, 4, 4)),
            error("storage twice", operation, s -> {
                s.stored();
                GLSMTextures.glTexStorage2D(T2D, 1, RGBA8, 2, 2);
            }),
            error("an image over storage", operation, s -> {
                s.stored();
                Tex.image(T2D, 0, RGBA8, 1, 1, RGBA, UBYTE);
            }));
    }

    private void stored() {
        tex.texture(T2D);
        GLSMTextures.glTexStorage2D(T2D, 2, RGBA8, 2, 2);
        GlState.assertError(GL11.GL_NO_ERROR, () -> part(T2D, 0, 2), "storage takes texels");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errorsOf43")
    void anErrorOfGl43ChangesNothing(String name, int expected, Consumer<TextureSuite> call) {
        require(Need.GL_43);
        anErrorChangesNothing(name, expected, call);
    }
}
