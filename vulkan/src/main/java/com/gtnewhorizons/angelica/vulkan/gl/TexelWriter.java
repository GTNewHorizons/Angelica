package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;

@Accessors(fluent = true)
final class TexelWriter implements Destroyable {

    private enum Mode { COPY, SWAP_RED_BLUE, EXPAND, REORDER, PACK, DECODE, DEPTH_STENCIL }

    private static final int DECODED_BYTES = 4 * Float.BYTES;
    private static final double MAX_UINT24 = 0xFFFFFF;
    private static final double MAX_UINT32 = 0xFFFF_FFFFL;

    private FormatInfo to;
    private int format;
    private int type;
    @Getter(AccessLevel.PACKAGE) private int pixelBytes;
    private int swapUnit;
    private Mode mode;
    private @Nullable TexelLayout client;
    private int storedFormat;
    private int storedType;
    private int channelsFrom;
    private boolean clamped;
    private boolean expanded;
    @Getter(AccessLevel.PACKAGE) private int aspects;
    private int depthBytes;
    private long scratch;
    private final ScratchBlock rows = new ScratchBlock();

    void begin(FormatInfo to, int format, int type, boolean swapBytes) {
        this.to = to;
        this.format = format;
        this.type = type;
        pixelBytes = GLTypes.pixelBytes(format, type);
        swapUnit = swapBytes ? swapUnit(type) : 0;
        if (to.isColor()) beginColor();
        else beginDepthStencil();
    }

    private static int swapUnit(int type) {
        return type == GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV ? Integer.BYTES : PixelCodec.swapUnit(type);
    }

    private void beginColor() {
        aspects = VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        final TexelLayout texels = to.texels();
        storedFormat = texels == null ? GL11.GL_RGB : texels.glFormat();
        storedType = texels == null ? GL30.GL_UNSIGNED_INT_5_9_9_9_REV : texels.glType();
        final int base = to.baseFormat();
        final boolean spareChannels = to.channels() == 4 && base != GL11.GL_RGBA;
        clamped = to.numeric() == NumericType.FLOAT && (to.glNumeric() == NumericType.UNORM || to.glNumeric() == NumericType.SNORM);
        expanded = to.channels() == 4 && PixelCodec.expandsToRgba(base);
        channelsFrom = spareChannels && !expanded ? base : GL11.GL_RGBA;
        client = TexelLayout.forClient(format, type);
        mode = mode(texels, base, spareChannels);
    }

    private Mode mode(@Nullable TexelLayout texels, int base, boolean spareChannels) {
        if (clamped || expanded) return Mode.DECODE;
        final boolean matches = texels == null ? format == storedFormat && type == storedType : texels.matches(format, type);
        if (matches && !spareChannels) return Mode.COPY;
        if (client == TexelLayout.BGRA8_UNORM && texels == TexelLayout.RGBA8_UNORM && !spareChannels) return Mode.SWAP_RED_BLUE;
        if (format == GL11.GL_ALPHA && base != GL11.GL_ALPHA || client == null) {
            if (type == GL11.GL_UNSIGNED_BYTE && base == GL11.GL_RGBA && texels == TexelLayout.RGBA8_UNORM && PixelCodec.expandsToRgba(format)) return Mode.EXPAND;
            return isReordered(texels, base) ? Mode.REORDER : Mode.DECODE;
        }
        return Mode.PACK;
    }

    private boolean isReordered(@Nullable TexelLayout texels, int base) {
        if (texels == null || GLTypes.packedTexelBytes(type) != 0) return false;
        final boolean three = GLTypes.formatComponents(format) == 3;
        if (!three && !PixelCodec.isBgrFormat(format)) return false;
        return texels.matches(PixelCodec.isIntegerFormat(format) ? GL30.GL_RGBA_INTEGER : GL11.GL_RGBA, type) && (base == GL11.GL_RGBA || base == GL11.GL_RGB && three);
    }

    private void beginDepthStencil() {
        final int depth = format == GL11.GL_STENCIL_INDEX ? 0 : VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        final int stencil = format == GL11.GL_DEPTH_COMPONENT ? 0 : VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        aspects = to.glAspects() & (depth | stencil);
        depthBytes = (aspects & VK10.VK_IMAGE_ASPECT_DEPTH_BIT) != 0 ? to.copyBytes(VK10.VK_IMAGE_ASPECT_DEPTH_BIT) : 0;
        final boolean copied = aspects == VK10.VK_IMAGE_ASPECT_DEPTH_BIT ? depthBytes == Short.BYTES && type == GL11.GL_UNSIGNED_SHORT : aspects == VK10.VK_IMAGE_ASPECT_STENCIL_BIT && type == GL11.GL_UNSIGNED_BYTE;
        mode = copied ? Mode.COPY : Mode.DEPTH_STENCIL;
    }

    FormatInfo destination() {
        return to;
    }

    boolean copies() {
        return mode == Mode.COPY && swapUnit == 0;
    }

    int colorOrDepthBytes() {
        return to.isColor() ? to.texelBytes() : depthBytes;
    }

    boolean writesStencil() {
        return (aspects & VK10.VK_IMAGE_ASPECT_STENCIL_BIT) != 0;
    }

    void write(long source, long rowStride, int width, int height, long texels, long stencil) {
        final long rowBytes = (long) width * pixelBytes;
        if (swapUnit == 0 && mode == Mode.PACK) {
            pack(source, client, Math.toIntExact(rowStride), width, height, texels);
            return;
        }
        if (copies() && rowStride == rowBytes) {
            MemoryUtil.memCopy(source, colorOrDepthBytes() == 0 ? stencil : texels, rowBytes * height);
            return;
        }
        final long decoded = (long) width * DECODED_BYTES;
        scratch = rows.reserve(decoded + rowBytes);
        for (int y = 0; y < height; y++) {
            long row = source + y * rowStride;
            if (swapUnit != 0) {
                MemoryUtil.memCopy(row, scratch + decoded, rowBytes);
                row = scratch + decoded;
                PixelCodec.swapRow(row, (int) rowBytes, swapUnit);
            }
            writeRow(row, width, texels + (long) y * width * colorOrDepthBytes(), stencil + (long) y * width);
        }
    }

    private void writeRow(long row, int width, long texels, long stencil) {
        switch (mode) {
            case COPY -> MemoryUtil.memCopy(row, colorOrDepthBytes() == 0 ? stencil : texels, (long) width * pixelBytes);
            case SWAP_RED_BLUE -> swapRedBlue(row, width, texels);
            case EXPAND -> PixelCodec.expandToRgba(format, row, width, texels);
            case REORDER -> PixelCodec.reorderToRgba(format, type, row, width, texels);
            case PACK -> pack(row, client, width * pixelBytes, width, 1, texels);
            case DECODE -> {
                final TexelLayout decoded = PixelCodec.decodeToRgba32(format, type, row, width, scratch);
                if (clamped) clamp(width);
                if (expanded) expand(width);
                pack(scratch, decoded, width * DECODED_BYTES, width, 1, texels);
            }
            case DEPTH_STENCIL -> {
                if (depthBytes != 0) writeDepth(row, width, texels);
                if (writesStencil()) {
                    for (int x = 0; x < width; x++) {
                        MemoryUtil.memPutByte(stencil + x, (byte) stencil(row + (long) x * pixelBytes, type));
                    }
                }
            }
        }
    }

    private static void swapRedBlue(long row, int width, long texels) {
        for (long end = row + (long) width * Integer.BYTES; row < end; row += Integer.BYTES, texels += Integer.BYTES) {
            final int v = MemoryUtil.memGetInt(row);
            MemoryUtil.memPutInt(texels, v & 0xFF00FF00 | v >>> 16 & 0xFF | (v & 0xFF) << 16);
        }
    }

    private void pack(long source, TexelLayout layout, int rowStride, int width, int height, long texels) {
        PixelCodec.packColor(source, layout, channelsFrom, rowStride, width, height, false, false, storedFormat, storedType, PackState.TIGHT, texels);
    }

    private void clamp(int width) {
        final float least = to.glNumeric() == NumericType.SNORM ? -1.0f : 0.0f;
        for (long p = scratch, end = scratch + (long) width * DECODED_BYTES; p < end; p += Float.BYTES) {
            MemoryUtil.memPutFloat(p, Math.clamp(MemoryUtil.memGetFloat(p), least, 1.0f));
        }
    }

    private void expand(int width) {
        final int base = to.baseFormat();
        final int one = to.isInteger() ? 1 : Float.floatToRawIntBits(1.0f);
        for (long p = scratch, end = scratch + (long) width * DECODED_BYTES; p < end; p += DECODED_BYTES) {
            final int color = base == GL11.GL_ALPHA ? one : MemoryUtil.memGetInt(p);
            for (int channel = 0; channel < 3; channel++) {
                MemoryUtil.memPutInt(p + (long) channel * Integer.BYTES, color);
            }
            if (base == GL11.GL_LUMINANCE) MemoryUtil.memPutInt(p + 3L * Integer.BYTES, one);
        }
    }

    private void writeDepth(long row, int width, long texels) {
        final boolean unorm24 = TextureReadback.isUnorm24(to.vkFormat());
        for (int x = 0; x < width; x++) {
            final double depth = Math.clamp(depth(row + (long) x * pixelBytes, type), 0.0, 1.0);
            final long texel = texels + (long) x * depthBytes;
            if (depthBytes == Short.BYTES) MemoryUtil.memPutShort(texel, (short) PixelCodec.floatToUnorm((float) depth, Short.SIZE));
            else if (unorm24) MemoryUtil.memPutInt(texel, (int) Math.rint(depth * MAX_UINT24));
            else MemoryUtil.memPutFloat(texel, (float) depth);
        }
    }

    static double depth(long pixel, int type) {
        return switch (type) {
            case GL11.GL_UNSIGNED_BYTE -> PixelCodec.unormToFloat(MemoryUtil.memGetByte(pixel) & 0xFF, Byte.SIZE);
            case GL11.GL_BYTE -> PixelCodec.snormToFloat(MemoryUtil.memGetByte(pixel), Byte.SIZE);
            case GL11.GL_UNSIGNED_SHORT -> PixelCodec.unormToFloat(MemoryUtil.memGetShort(pixel) & 0xFFFF, Short.SIZE);
            case GL11.GL_SHORT -> PixelCodec.snormToFloat(MemoryUtil.memGetShort(pixel), Short.SIZE);
            case GL11.GL_UNSIGNED_INT -> (MemoryUtil.memGetInt(pixel) & 0xFFFF_FFFFL) / MAX_UINT32;
            case GL11.GL_INT -> (double) MemoryUtil.memGetInt(pixel) / Integer.MAX_VALUE;
            case GL30.GL_HALF_FLOAT -> PixelCodec.halfToFloat(MemoryUtil.memGetShort(pixel) & 0xFFFF);
            case GL30.GL_UNSIGNED_INT_24_8 -> (MemoryUtil.memGetInt(pixel) >>> Byte.SIZE) / MAX_UINT24;
            default -> MemoryUtil.memGetFloat(pixel);
        };
    }

    static int stencil(long pixel, int type) {
        return switch (type) {
            case GL11.GL_UNSIGNED_SHORT, GL11.GL_SHORT -> MemoryUtil.memGetShort(pixel);
            case GL11.GL_UNSIGNED_INT, GL11.GL_INT, GL30.GL_UNSIGNED_INT_24_8 -> MemoryUtil.memGetInt(pixel);
            case GL11.GL_FLOAT -> (int) MemoryUtil.memGetFloat(pixel);
            case GL30.GL_HALF_FLOAT -> (int) PixelCodec.halfToFloat(MemoryUtil.memGetShort(pixel) & 0xFFFF);
            case GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV -> MemoryUtil.memGetInt(pixel + Float.BYTES);
            default -> MemoryUtil.memGetByte(pixel);
        };
    }

    @Override
    public void destroy() {
        rows.destroy();
    }
}
