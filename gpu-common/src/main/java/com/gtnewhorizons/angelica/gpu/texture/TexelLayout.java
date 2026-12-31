package com.gtnewhorizons.angelica.gpu.texture;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTTextureInteger;
import org.lwjgl.opengl.EXTTextureSRGBR8;
import org.lwjgl.opengl.EXTTextureSRGBRG8;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteOrder;

import static com.gtnewhorizons.angelica.gpu.texture.PixelCodec.*;

/** One byte per channel, R lowest: positions are byte offsets, or bit shifts when packed. */
public record TexelLayout(int kind, int texelBytes, boolean packed, int unitBytes, int channelBits, int channelPositions, int glFormat, int glType) {

    static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    public static final TexelLayout R8_UNORM = components(K_UNORM, 1, 1, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout RG8_UNORM = components(K_UNORM, 1, 2, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout RGBA8_UNORM = components(K_UNORM, 1, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout BGRA8_UNORM = new TexelLayout(K_UNORM, 4, false, 1, channels(8, 8, 8, 8), channels(2, 1, 0, 3), GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout A8_UNORM = new TexelLayout(K_UNORM, 1, false, 1, channels(0, 0, 0, 8), 0, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout R16_UNORM = components(K_UNORM, 2, 1, GL11.GL_RED, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout RG16_UNORM = components(K_UNORM, 2, 2, GL30.GL_RG, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout RGBA16_UNORM = components(K_UNORM, 2, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout R8_SNORM = components(K_SNORM, 1, 1, GL11.GL_RED, GL11.GL_BYTE);
    public static final TexelLayout RG8_SNORM = components(K_SNORM, 1, 2, GL30.GL_RG, GL11.GL_BYTE);
    public static final TexelLayout RGBA8_SNORM = components(K_SNORM, 1, 4, GL11.GL_RGBA, GL11.GL_BYTE);
    public static final TexelLayout R16_SNORM = components(K_SNORM, 2, 1, GL11.GL_RED, GL11.GL_SHORT);
    public static final TexelLayout RG16_SNORM = components(K_SNORM, 2, 2, GL30.GL_RG, GL11.GL_SHORT);
    public static final TexelLayout RGBA16_SNORM = components(K_SNORM, 2, 4, GL11.GL_RGBA, GL11.GL_SHORT);
    public static final TexelLayout R16_FLOAT = components(K_FLOAT, 2, 1, GL11.GL_RED, GL30.GL_HALF_FLOAT);
    public static final TexelLayout RG16_FLOAT = components(K_FLOAT, 2, 2, GL30.GL_RG, GL30.GL_HALF_FLOAT);
    public static final TexelLayout RGBA16_FLOAT = components(K_FLOAT, 2, 4, GL11.GL_RGBA, GL30.GL_HALF_FLOAT);
    public static final TexelLayout R32_FLOAT = components(K_FLOAT, 4, 1, GL11.GL_RED, GL11.GL_FLOAT);
    public static final TexelLayout RG32_FLOAT = components(K_FLOAT, 4, 2, GL30.GL_RG, GL11.GL_FLOAT);
    public static final TexelLayout RGBA32_FLOAT = components(K_FLOAT, 4, 4, GL11.GL_RGBA, GL11.GL_FLOAT);
    public static final TexelLayout R11G11B10_UFLOAT = packedWord(K_FLOAT, 4, channels(11, 11, 10, 0), channels(0, 11, 22, 0), GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV);
    public static final TexelLayout R10G10B10A2_UNORM = packedWord(K_UNORM, 4, channels(10, 10, 10, 2), channels(0, 10, 20, 30), GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV);
    public static final TexelLayout B5G6R5_UNORM = packedWord(K_UNORM, 2, channels(5, 6, 5, 0), channels(11, 5, 0, 0), GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5);
    public static final TexelLayout B5G5R5A1_UNORM = packedWord(K_UNORM, 2, channels(5, 5, 5, 1), channels(10, 5, 0, 15), GL12.GL_BGRA, GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV);
    public static final TexelLayout B4G4R4A4_UNORM = packedWord(K_UNORM, 2, channels(4, 4, 4, 4), channels(8, 4, 0, 12), GL12.GL_BGRA, GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV);
    public static final TexelLayout R8_UINT = components(K_UINT, 1, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout RG8_UINT = components(K_UINT, 1, 2, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout RGBA8_UINT = components(K_UINT, 1, 4, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE);
    public static final TexelLayout R16_UINT = components(K_UINT, 2, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout RG16_UINT = components(K_UINT, 2, 2, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout RGBA16_UINT = components(K_UINT, 2, 4, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT);
    public static final TexelLayout R32_UINT = components(K_UINT, 4, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT);
    public static final TexelLayout RG32_UINT = components(K_UINT, 4, 2, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT);
    public static final TexelLayout RGBA32_UINT = components(K_UINT, 4, 4, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT);
    public static final TexelLayout R8_SINT = components(K_SINT, 1, 1, GL30.GL_RED_INTEGER, GL11.GL_BYTE);
    public static final TexelLayout RG8_SINT = components(K_SINT, 1, 2, GL30.GL_RG_INTEGER, GL11.GL_BYTE);
    public static final TexelLayout RGBA8_SINT = components(K_SINT, 1, 4, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE);
    public static final TexelLayout R16_SINT = components(K_SINT, 2, 1, GL30.GL_RED_INTEGER, GL11.GL_SHORT);
    public static final TexelLayout RG16_SINT = components(K_SINT, 2, 2, GL30.GL_RG_INTEGER, GL11.GL_SHORT);
    public static final TexelLayout RGBA16_SINT = components(K_SINT, 2, 4, GL30.GL_RGBA_INTEGER, GL11.GL_SHORT);
    public static final TexelLayout R32_SINT = components(K_SINT, 4, 1, GL30.GL_RED_INTEGER, GL11.GL_INT);
    public static final TexelLayout RG32_SINT = components(K_SINT, 4, 2, GL30.GL_RG_INTEGER, GL11.GL_INT);
    public static final TexelLayout RGBA32_SINT = components(K_SINT, 4, 4, GL30.GL_RGBA_INTEGER, GL11.GL_INT);
    public static final TexelLayout R10G10B10A2_UINT = packedWord(K_UINT, 4, channels(10, 10, 10, 2), channels(0, 10, 20, 30), GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV);
    public static final TexelLayout RGB32_FLOAT = components(K_FLOAT, 4, 3, GL11.GL_RGB, GL11.GL_FLOAT);
    public static final TexelLayout RGB32_UINT = components(K_UINT, 4, 3, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_INT);
    public static final TexelLayout RGB32_SINT = components(K_SINT, 4, 3, GL30.GL_RGB_INTEGER, GL11.GL_INT);

    private static final TexelLayout RGB8_UNORM = components(K_UNORM, 1, 3, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE);
    private static final TexelLayout RGB8_SNORM = components(K_SNORM, 1, 3, GL11.GL_RGB, GL11.GL_BYTE);
    private static final TexelLayout RGB8_UINT = components(K_UINT, 1, 3, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_BYTE);
    private static final TexelLayout RGB8_SINT = components(K_SINT, 1, 3, GL30.GL_RGB_INTEGER, GL11.GL_BYTE);
    private static final TexelLayout RGB16_UNORM = components(K_UNORM, 2, 3, GL11.GL_RGB, GL11.GL_UNSIGNED_SHORT);
    private static final TexelLayout RGB16_SNORM = components(K_SNORM, 2, 3, GL11.GL_RGB, GL11.GL_SHORT);
    private static final TexelLayout RGB16_FLOAT = components(K_FLOAT, 2, 3, GL11.GL_RGB, GL30.GL_HALF_FLOAT);
    private static final TexelLayout RGB16_UINT = components(K_UINT, 2, 3, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_SHORT);
    private static final TexelLayout RGB16_SINT = components(K_SINT, 2, 3, GL30.GL_RGB_INTEGER, GL11.GL_SHORT);

    private static final TexelLayout[] CLIENT_LAYOUTS = {
        R8_UNORM, RG8_UNORM, RGBA8_UNORM, BGRA8_UNORM, A8_UNORM, R16_UNORM, RG16_UNORM, RGBA16_UNORM,
        R8_SNORM, RG8_SNORM, RGBA8_SNORM, R16_SNORM, RG16_SNORM, RGBA16_SNORM,
        R16_FLOAT, RG16_FLOAT, RGBA16_FLOAT, R32_FLOAT, RG32_FLOAT, RGBA32_FLOAT,
        R11G11B10_UFLOAT, R10G10B10A2_UNORM, B5G6R5_UNORM, B5G5R5A1_UNORM, B4G4R4A4_UNORM,
        R8_UINT, RG8_UINT, RGBA8_UINT, R16_UINT, RG16_UINT, RGBA16_UINT, R32_UINT, RG32_UINT, RGBA32_UINT,
        R8_SINT, RG8_SINT, RGBA8_SINT, R16_SINT, RG16_SINT, RGBA16_SINT, R32_SINT, RG32_SINT, RGBA32_SINT,
    };

    private static int channels(int r, int g, int b, int a) {
        return r | (g << 8) | (b << 16) | (a << 24);
    }

    private static TexelLayout components(int kind, int componentBytes, int count, int glFormat, int glType) {
        int bits = 0;
        int positions = 0;
        for (int ch = 0; ch < count; ch++) {
            bits |= (componentBytes * 8) << (ch << 3);
            positions |= (ch * componentBytes) << (ch << 3);
        }
        return new TexelLayout(kind, componentBytes * count, false, componentBytes, bits, positions, glFormat, glType);
    }

    private static TexelLayout packedWord(int kind, int wordBytes, int bits, int shifts, int glFormat, int glType) {
        return new TexelLayout(kind, wordBytes, true, wordBytes, bits, shifts, glFormat, glType);
    }

    public TexelLayout asAlpha() {
        return new TexelLayout(kind, texelBytes, packed, unitBytes, channels(0, 0, 0, bits(CH_R)), channels(0, 0, 0, position(CH_R)),
            isInteger() ? GL30.GL_ALPHA_INTEGER : GL11.GL_ALPHA, glType);
    }

    public TexelLayout asLuminanceAlpha() {
        return new TexelLayout(kind, texelBytes, packed, unitBytes, channels(bits(CH_R), 0, 0, bits(CH_G)), channels(position(CH_R), 0, 0, position(CH_G)),
            isInteger() ? EXTTextureInteger.GL_LUMINANCE_ALPHA_INTEGER_EXT : GL11.GL_LUMINANCE_ALPHA, glType);
    }

    public static TexelLayout forClient(int format, int type) {
        for (TexelLayout layout : CLIENT_LAYOUTS) {
            if (layout.matches(format, type)) return layout;
        }
        return null;
    }

    public static @Nullable TexelLayout ofTexelBuffer(int glInternalFormat) {
        return switch (glInternalFormat) {
            case GL30.GL_R8 -> R8_UNORM;
            case GL30.GL_R16 -> R16_UNORM;
            case GL30.GL_R16F -> R16_FLOAT;
            case GL30.GL_R32F -> R32_FLOAT;
            case GL30.GL_R8I -> R8_SINT;
            case GL30.GL_R16I -> R16_SINT;
            case GL30.GL_R32I -> R32_SINT;
            case GL30.GL_R8UI -> R8_UINT;
            case GL30.GL_R16UI -> R16_UINT;
            case GL30.GL_R32UI -> R32_UINT;
            case GL30.GL_RG8 -> RG8_UNORM;
            case GL30.GL_RG16 -> RG16_UNORM;
            case GL30.GL_RG16F -> RG16_FLOAT;
            case GL30.GL_RG32F -> RG32_FLOAT;
            case GL30.GL_RG8I -> RG8_SINT;
            case GL30.GL_RG16I -> RG16_SINT;
            case GL30.GL_RG32I -> RG32_SINT;
            case GL30.GL_RG8UI -> RG8_UINT;
            case GL30.GL_RG16UI -> RG16_UINT;
            case GL30.GL_RG32UI -> RG32_UINT;
            case GL30.GL_RGB32F -> RGB32_FLOAT;
            case GL30.GL_RGB32I -> RGB32_SINT;
            case GL30.GL_RGB32UI -> RGB32_UINT;
            case GL11.GL_RGBA8 -> RGBA8_UNORM;
            case GL11.GL_RGBA16 -> RGBA16_UNORM;
            case GL30.GL_RGBA16F -> RGBA16_FLOAT;
            case GL30.GL_RGBA32F -> RGBA32_FLOAT;
            case GL30.GL_RGBA8I -> RGBA8_SINT;
            case GL30.GL_RGBA16I -> RGBA16_SINT;
            case GL30.GL_RGBA32I -> RGBA32_SINT;
            case GL30.GL_RGBA8UI -> RGBA8_UINT;
            case GL30.GL_RGBA16UI -> RGBA16_UINT;
            case GL30.GL_RGBA32UI -> RGBA32_UINT;
            default -> null;
        };
    }

    public static @Nullable TexelLayout ofSized(int glInternalFormat) {
        return switch (glInternalFormat) {
            case EXTTextureSRGBR8.GL_SR8_EXT -> R8_UNORM;
            case EXTTextureSRGBRG8.GL_SRG8_EXT -> RG8_UNORM;
            case GL11.GL_RGB8, GL21.GL_SRGB8 -> RGB8_UNORM;
            case GL21.GL_SRGB8_ALPHA8 -> RGBA8_UNORM;
            case GL31.GL_R8_SNORM -> R8_SNORM;
            case GL31.GL_RG8_SNORM -> RG8_SNORM;
            case GL31.GL_RGB8_SNORM -> RGB8_SNORM;
            case GL31.GL_RGBA8_SNORM -> RGBA8_SNORM;
            case GL31.GL_R16_SNORM -> R16_SNORM;
            case GL31.GL_RG16_SNORM -> RG16_SNORM;
            case GL31.GL_RGB16_SNORM -> RGB16_SNORM;
            case GL31.GL_RGBA16_SNORM -> RGBA16_SNORM;
            case GL30.GL_RGB8UI -> RGB8_UINT;
            case GL30.GL_RGB8I -> RGB8_SINT;
            case GL11.GL_RGB16 -> RGB16_UNORM;
            case GL30.GL_RGB16F -> RGB16_FLOAT;
            case GL30.GL_RGB16UI -> RGB16_UINT;
            case GL30.GL_RGB16I -> RGB16_SINT;
            case GL30.GL_R11F_G11F_B10F -> R11G11B10_UFLOAT;
            case GL11.GL_RGB10_A2 -> R10G10B10A2_UNORM;
            case GL33.GL_RGB10_A2UI -> R10G10B10A2_UINT;
            default -> ofTexelBuffer(glInternalFormat);
        };
    }

    public int bits(int ch) {
        return ch < CH_R || ch > CH_A ? 0 : (channelBits >>> (ch << 3)) & 0xFF;
    }

    int position(int ch) {
        return (channelPositions >>> (ch << 3)) & 0xFF;
    }

    public boolean isInteger() {
        return kind == K_UINT || kind == K_SINT;
    }

    boolean isUnorm8x4() {
        return kind == K_UNORM && !packed && unitBytes == 1 && texelBytes == 4;
    }

    public boolean matches(int format, int type) {
        if (glFormat != format) return false;
        return glType == type
            || LITTLE_ENDIAN && type == GL12.GL_UNSIGNED_INT_8_8_8_8_REV && glType == GL11.GL_UNSIGNED_BYTE && (format == GL11.GL_RGBA || format == GL12.GL_BGRA);
    }

    private int readWord(long t) {
        return unitBytes == 2 ? MemoryUtil.memGetShort(t) & 0xFFFF : MemoryUtil.memGetInt(t);
    }

    long raw(long t, int ch) {
        if (packed) return (readWord(t) >>> position(ch)) & ((1 << bits(ch)) - 1);
        final long p = t + position(ch);
        final boolean signed = kind == K_SNORM || kind == K_SINT;
        return switch (unitBytes) {
            case 1 -> signed ? MemoryUtil.memGetByte(p) : MemoryUtil.memGetByte(p) & 0xFFL;
            case 2 -> signed ? MemoryUtil.memGetShort(p) : MemoryUtil.memGetShort(p) & 0xFFFFL;
            default -> signed ? MemoryUtil.memGetInt(p) : MemoryUtil.memGetInt(p) & 0xFFFFFFFFL;
        };
    }

    float decode(long t, int ch, int bits) {
        if (kind == K_UNORM) return unormToFloat(raw(t, ch), bits);
        if (kind == K_SNORM) return snormToFloat(raw(t, ch), bits);
        if (packed) {
            final int v = (readWord(t) >>> position(ch)) & ((1 << bits) - 1);
            return bits == 11 ? uf11ToFloat(v) : uf10ToFloat(v);
        }
        if (unitBytes == 2) return halfToFloat(MemoryUtil.memGetShort(t + position(ch)) & 0xFFFF);
        return MemoryUtil.memGetFloat(t + position(ch));
    }
}
