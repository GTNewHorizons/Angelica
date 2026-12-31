package com.gtnewhorizons.angelica.vulkan.resource;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.util.function.IntUnaryOperator;

public final class VertexFormats {

    private static final int[] TYPES = {
        GL11.GL_BYTE, GL11.GL_UNSIGNED_BYTE, GL11.GL_SHORT, GL11.GL_UNSIGNED_SHORT, GL11.GL_INT, GL11.GL_UNSIGNED_INT, GL30.GL_HALF_FLOAT,
        GL11.GL_FLOAT, GL11.GL_DOUBLE, GL41.GL_FIXED, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, GL33.GL_INT_2_10_10_10_REV,
        GL30.GL_UNSIGNED_INT_10F_11F_11F_REV};
    private static final int SIZES = 5;
    private static final int FLAGS = 4;

    private static final int UNORM = 0, SNORM = 1, USCALED = 2, SSCALED = 3, UINT = 4, SINT = 5, SFLOAT = 6;

    private static final int[] BYTES = {VK10.VK_FORMAT_R8_UNORM, VK10.VK_FORMAT_R8G8_UNORM, VK10.VK_FORMAT_R8G8B8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM};
    private static final int[] SHORTS = {VK10.VK_FORMAT_R16_UNORM, VK10.VK_FORMAT_R16G16_UNORM, VK10.VK_FORMAT_R16G16B16_UNORM, VK10.VK_FORMAT_R16G16B16A16_UNORM};
    private static final int[] WORDS = {VK10.VK_FORMAT_R32_UINT, VK10.VK_FORMAT_R32G32_UINT, VK10.VK_FORMAT_R32G32B32_UINT, VK10.VK_FORMAT_R32G32B32A32_UINT};

    private final int[] formats = new int[TYPES.length * SIZES * FLAGS];

    public VertexFormats(IntUnaryOperator bufferFeatures) {
        for (int type : TYPES) {
            for (int s = 0; s < SIZES; s++) {
                final int size = s == 4 ? GL12.GL_BGRA : s + 1;
                for (int flags = 0; flags < FLAGS; flags++) {
                    formats[(typeIndex(type) * SIZES + s) * FLAGS + flags] = build(bufferFeatures, size, type, (flags & 1) != 0, (flags & 2) != 0);
                }
            }
        }
    }

    public static VertexFormats of(VkPhysicalDevice device) {
        return new VertexFormats(format -> FormatTable.bufferFeatures(device, format));
    }

    public int resolve(int size, int type, boolean normalized, boolean integer) {
        final int s = size == GL12.GL_BGRA ? 4 : size - 1;
        return formats[(typeIndex(type) * SIZES + s) * FLAGS + (normalized ? 1 : 0) + (integer ? 2 : 0)];
    }

    private static int typeIndex(int type) {
        for (int i = 0; i < TYPES.length; i++) {
            if (TYPES[i] == type) return i;
        }
        return -1;
    }

    private static int build(IntUnaryOperator bufferFeatures, int size, int type, boolean normalized, boolean integer) {
        final int exact = exact(size, type, normalized, integer);
        return exact != VK10.VK_FORMAT_UNDEFINED && (bufferFeatures.applyAsInt(exact) & VK10.VK_FORMAT_FEATURE_VERTEX_BUFFER_BIT) != 0 ? exact : VK10.VK_FORMAT_UNDEFINED;
    }

    private static int exact(int size, int type, boolean normalized, boolean integer) {
        final boolean bgra = size == GL12.GL_BGRA;
        final int c = bgra ? 3 : size - 1;
        return switch (type) {
            case GL11.GL_UNSIGNED_BYTE -> bgra ? VK10.VK_FORMAT_B8G8R8A8_UNORM : BYTES[c] + variant(false, normalized, integer);
            case GL11.GL_BYTE -> BYTES[c] + variant(true, normalized, integer);
            case GL11.GL_UNSIGNED_SHORT -> SHORTS[c] + variant(false, normalized, integer);
            case GL11.GL_SHORT -> SHORTS[c] + variant(true, normalized, integer);
            case GL11.GL_UNSIGNED_INT -> integer ? WORDS[c] : VK10.VK_FORMAT_UNDEFINED;
            case GL11.GL_INT -> integer ? WORDS[c] + 1 : VK10.VK_FORMAT_UNDEFINED;
            case GL30.GL_HALF_FLOAT -> SHORTS[c] + SFLOAT;
            case GL11.GL_FLOAT -> WORDS[c] + 2;
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV -> packed(false, bgra, normalized);
            case GL33.GL_INT_2_10_10_10_REV -> packed(true, bgra, normalized);
            case GL30.GL_UNSIGNED_INT_10F_11F_11F_REV -> VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32;
            default -> VK10.VK_FORMAT_UNDEFINED;
        };
    }

    private static int variant(boolean signed, boolean normalized, boolean integer) {
        if (integer) return signed ? SINT : UINT;
        if (normalized) return signed ? SNORM : UNORM;
        return signed ? SSCALED : USCALED;
    }

    private static int packed(boolean signed, boolean bgra, boolean normalized) {
        final int base = bgra ? VK10.VK_FORMAT_A2R10G10B10_UNORM_PACK32 : VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32;
        return base + variant(signed, normalized, false);
    }
}
