package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

record TextureChecks(int maxSize, int max3D, int maxCube, int maxRectangle, int maxLayers) {

    private static final FormatTable NAMES = new FormatTable(_ -> 0);

    static TextureChecks of(GlLimits limits) {
        return new TextureChecks((int) limits.get(GL11.GL_MAX_TEXTURE_SIZE, 0), (int) limits.get(GL12.GL_MAX_3D_TEXTURE_SIZE, 0), (int) limits.get(GL13.GL_MAX_CUBE_MAP_TEXTURE_SIZE, 0),
            (int) limits.get(GL31.GL_MAX_RECTANGLE_TEXTURE_SIZE, 0), (int) limits.get(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS, 0));
    }

    static int objectTarget(int target) {
        return switch (target) {
            case GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_X, GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_Y, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Y,
                 GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_Z, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z, GL13.GL_PROXY_TEXTURE_CUBE_MAP -> GL13.GL_TEXTURE_CUBE_MAP;
            case GL11.GL_PROXY_TEXTURE_1D -> GL11.GL_TEXTURE_1D;
            case GL11.GL_PROXY_TEXTURE_2D -> GL11.GL_TEXTURE_2D;
            case GL12.GL_PROXY_TEXTURE_3D -> GL12.GL_TEXTURE_3D;
            case GL30.GL_PROXY_TEXTURE_1D_ARRAY -> GL30.GL_TEXTURE_1D_ARRAY;
            case GL30.GL_PROXY_TEXTURE_2D_ARRAY -> GL30.GL_TEXTURE_2D_ARRAY;
            case GL31.GL_PROXY_TEXTURE_RECTANGLE -> GL31.GL_TEXTURE_RECTANGLE;
            case GL40.GL_PROXY_TEXTURE_CUBE_MAP_ARRAY -> GL40.GL_TEXTURE_CUBE_MAP_ARRAY;
            default -> target;
        };
    }

    static boolean isImageTarget(int dimensions, int target) {
        return switch (objectTarget(target)) {
            case GL11.GL_TEXTURE_1D -> dimensions == 1;
            case GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_1D_ARRAY, GL31.GL_TEXTURE_RECTANGLE -> dimensions == 2;
            case GL13.GL_TEXTURE_CUBE_MAP -> dimensions == 2 && target != GL13.GL_TEXTURE_CUBE_MAP;
            case GL12.GL_TEXTURE_3D, GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> dimensions == 3;
            default -> false;
        };
    }

    static boolean isSubImageTarget(int dimensions, int target) {
        return isImageTarget(dimensions, target) && !TextureTargets.isProxyTarget(target);
    }

    static boolean isStorage2DTarget(int target) {
        return target == GL13.GL_TEXTURE_CUBE_MAP || isImageTarget(2, target) && !isFace(target);
    }

    static boolean isFace(int target) {
        return target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
    }

    int maxLevels(int target) {
        final int size = switch (objectTarget(target)) {
            case GL31.GL_TEXTURE_RECTANGLE, GL31.GL_TEXTURE_BUFFER -> 1;
            case GL12.GL_TEXTURE_3D -> max3D;
            case GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> maxCube;
            default -> maxSize;
        };
        return Math.min(TextureObject.MAX_LEVELS, TextureInfo.defaultMipLevels(size, 1));
    }

    private boolean isLevel(int target, int level) {
        return level >= 0 && level < maxLevels(target);
    }

    boolean isLegalSize(int target, int level, int width, int height, int depth) {
        return switch (objectTarget(target)) {
            case GL11.GL_TEXTURE_1D -> width <= maxSize >> level;
            case GL11.GL_TEXTURE_2D -> width <= maxSize >> level && height <= maxSize >> level;
            case GL12.GL_TEXTURE_3D -> width <= max3D >> level && height <= max3D >> level && depth <= max3D >> level;
            case GL31.GL_TEXTURE_RECTANGLE -> width <= maxRectangle && height <= maxRectangle;
            case GL13.GL_TEXTURE_CUBE_MAP -> width == height && width <= maxCube >> level;
            case GL30.GL_TEXTURE_1D_ARRAY -> width <= maxSize >> level && height <= maxLayers;
            case GL30.GL_TEXTURE_2D_ARRAY -> width <= maxSize >> level && height <= maxSize >> level && depth <= maxLayers;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> width == height && width <= maxCube >> level && depth <= maxLayers && depth % 6 == 0;
            default -> throw new IllegalArgumentException("no image size for target 0x" + Integer.toHexString(target));
        };
    }

    int imageErrorBeforeBuffer(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type) {
        if (!isLevel(target, level) || border != 0 || width < 0 || height < 0 || depth < 0) return GL11.GL_INVALID_VALUE;
        final int error = PixelCodec.checkFormatAndType(format, type);
        if (error != GL11.GL_NO_ERROR) return error;
        return baseFormat(internalFormat) < 0 ? GL11.GL_INVALID_VALUE : GL11.GL_NO_ERROR;
    }

    static int imageFormats(int target, int internalFormat, boolean integerTexture, int format, boolean immutable) {
        return !agree(baseFormat(internalFormat), format) || !isFormatForTarget(target, internalFormat) || PixelCodec.isIntegerFormat(format) != integerTexture || immutable ? GL11.GL_INVALID_OPERATION : GL11.GL_NO_ERROR;
    }

    int subImageErrorBeforeBuffer(int target, int level, @Nullable Level image, int width, int height, int depth, int format, int type) {
        if (!isLevel(target, level) || width < 0 || height < 0 || depth < 0) return GL11.GL_INVALID_VALUE;
        if (image == null) return GL11.GL_INVALID_OPERATION;
        final int error = PixelCodec.checkFormatAndType(format, type);
        if (error != GL11.GL_NO_ERROR) return error;
        return agree(baseFormat(image.internalFormat()), format) ? GL11.GL_NO_ERROR : GL11.GL_INVALID_OPERATION;
    }

    static int subImageErrorAfterBuffer(Level image, int x, int y, int z, int width, int height, int depth, int format) {
        if (x < 0 || y < 0 || z < 0 || x > image.width() - width || y > image.height() - height || z > image.depth() - depth) return GL11.GL_INVALID_VALUE;
        return PixelCodec.isIntegerFormat(format) == image.format().isInteger() ? GL11.GL_NO_ERROR : GL11.GL_INVALID_OPERATION;
    }

    int storageArguments(int target, int levels, int internalFormat, int width, int height, boolean defaultObject, boolean immutable) {
        if (width < 1 || height < 1 || levels < 1) return GL11.GL_INVALID_VALUE;
        if (levels > maxLevels(target) || levels > TextureObject.fullChain(objectTarget(target), width, height, 1)) return GL11.GL_INVALID_OPERATION;
        return defaultObject || immutable || !isFormatForTarget(target, internalFormat) ? GL11.GL_INVALID_OPERATION : GL11.GL_NO_ERROR;
    }

    static boolean isStorageFormat(int internalFormat) {
        return switch (internalFormat) {
            case 1, 2, 3, 4, GL11.GL_ALPHA, GL11.GL_LUMINANCE, GL11.GL_LUMINANCE_ALPHA, GL11.GL_INTENSITY, GL11.GL_RED, GL30.GL_RG, GL11.GL_RGB, GL11.GL_RGBA, GL12.GL_BGRA,
                 GL11.GL_DEPTH_COMPONENT, GL30.GL_DEPTH_STENCIL, GL13.GL_COMPRESSED_ALPHA, GL13.GL_COMPRESSED_LUMINANCE_ALPHA, GL13.GL_COMPRESSED_LUMINANCE, GL13.GL_COMPRESSED_INTENSITY,
                 GL13.GL_COMPRESSED_RGB, GL13.GL_COMPRESSED_RGBA, GL21.GL_COMPRESSED_SRGB, GL21.GL_COMPRESSED_SRGB_ALPHA -> false;
            default -> baseFormat(internalFormat) >= 0;
        };
    }

    static int baseFormat(int internalFormat) {
        return NAMES.isKnown(internalFormat) ? PixelCodec.glBaseFormat(internalFormat) : -1;
    }

    private static boolean isDepth(int baseFormat) {
        return PixelCodec.isDepthFormat(baseFormat) || PixelCodec.isDepthStencilFormat(baseFormat);
    }

    private static boolean agree(int baseFormat, int format) {
        return PixelCodec.isColorFormat(baseFormat) == PixelCodec.isColorFormat(format) && isDepth(baseFormat) == isDepth(format);
    }

    private static boolean isFormatForTarget(int target, int internalFormat) {
        return objectTarget(target) != GL12.GL_TEXTURE_3D || PixelCodec.isColorFormat(baseFormat(internalFormat));
    }
}
