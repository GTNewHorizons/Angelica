package com.gtnewhorizons.angelica.glsm.states;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL42;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public record PixelStoreState(
    int alignment,
    int rowLength,
    int skipRows,
    int skipPixels,
    int imageHeight,
    int skipImages,
    boolean swapBytes,
    boolean lsbFirst,
    int compressedBlockWidth,
    int compressedBlockHeight,
    int compressedBlockDepth,
    int compressedBlockSize
) {
    public static final PixelStoreState DEFAULT = new PixelStoreState(4, 0, 0, 0, 0, 0, false, false, 0, 0, 0, 0);

    public boolean isDefault() {
        return this.equals(DEFAULT);
    }

    public static boolean isPack(int pname) {
        return switch (pname) {
            case GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
                 GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES, GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
                 GL42.GL_PACK_COMPRESSED_BLOCK_WIDTH, GL42.GL_PACK_COMPRESSED_BLOCK_HEIGHT, GL42.GL_PACK_COMPRESSED_BLOCK_DEPTH,
                 GL42.GL_PACK_COMPRESSED_BLOCK_SIZE -> true;
            default -> false;
        };
    }

    public static boolean isPixelStore(int pname) {
        return switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT, GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS,
                 GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_UNPACK_SKIP_IMAGES, GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST,
                 GL42.GL_UNPACK_COMPRESSED_BLOCK_WIDTH, GL42.GL_UNPACK_COMPRESSED_BLOCK_HEIGHT, GL42.GL_UNPACK_COMPRESSED_BLOCK_DEPTH,
                 GL42.GL_UNPACK_COMPRESSED_BLOCK_SIZE -> true;
            default -> isPack(pname);
        };
    }

    public PixelStoreState with(int pname, int param) {
        return switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT, GL11.GL_PACK_ALIGNMENT -> (param == alignment || (param != 1 && param != 2 && param != 4 && param != 8)) ? this : new PixelStoreState(param, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_PACK_ROW_LENGTH -> (param == rowLength || param < 0) ? this : new PixelStoreState(alignment, param, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_PACK_SKIP_ROWS -> (param == skipRows || param < 0) ? this : new PixelStoreState(alignment, rowLength, param, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL11.GL_UNPACK_SKIP_PIXELS, GL11.GL_PACK_SKIP_PIXELS -> (param == skipPixels || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, param, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_PACK_IMAGE_HEIGHT -> (param == imageHeight || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, param, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL12.GL_UNPACK_SKIP_IMAGES, GL12.GL_PACK_SKIP_IMAGES -> (param == skipImages || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, param, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_PACK_SWAP_BYTES -> (param != 0) == swapBytes ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, param != 0, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL11.GL_UNPACK_LSB_FIRST, GL11.GL_PACK_LSB_FIRST -> (param != 0) == lsbFirst ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, param != 0, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_WIDTH, GL42.GL_PACK_COMPRESSED_BLOCK_WIDTH -> (param == compressedBlockWidth || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, param, compressedBlockHeight, compressedBlockDepth, compressedBlockSize);
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_HEIGHT, GL42.GL_PACK_COMPRESSED_BLOCK_HEIGHT -> (param == compressedBlockHeight || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, param, compressedBlockDepth, compressedBlockSize);
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_DEPTH, GL42.GL_PACK_COMPRESSED_BLOCK_DEPTH -> (param == compressedBlockDepth || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, param, compressedBlockSize);
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_SIZE, GL42.GL_PACK_COMPRESSED_BLOCK_SIZE -> (param == compressedBlockSize || param < 0) ? this : new PixelStoreState(alignment, rowLength, skipRows, skipPixels, imageHeight, skipImages, swapBytes, lsbFirst, compressedBlockWidth, compressedBlockHeight, compressedBlockDepth, param);
            default -> this;
        };
    }

    public int get(int pname) {
        return switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT, GL11.GL_PACK_ALIGNMENT -> alignment;
            case GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_PACK_ROW_LENGTH -> rowLength;
            case GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_PACK_SKIP_ROWS -> skipRows;
            case GL11.GL_UNPACK_SKIP_PIXELS, GL11.GL_PACK_SKIP_PIXELS -> skipPixels;
            case GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_PACK_IMAGE_HEIGHT -> imageHeight;
            case GL12.GL_UNPACK_SKIP_IMAGES, GL12.GL_PACK_SKIP_IMAGES -> skipImages;
            case GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_PACK_SWAP_BYTES -> swapBytes ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_UNPACK_LSB_FIRST, GL11.GL_PACK_LSB_FIRST -> lsbFirst ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_WIDTH, GL42.GL_PACK_COMPRESSED_BLOCK_WIDTH -> compressedBlockWidth;
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_HEIGHT, GL42.GL_PACK_COMPRESSED_BLOCK_HEIGHT -> compressedBlockHeight;
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_DEPTH, GL42.GL_PACK_COMPRESSED_BLOCK_DEPTH -> compressedBlockDepth;
            case GL42.GL_UNPACK_COMPRESSED_BLOCK_SIZE, GL42.GL_PACK_COMPRESSED_BLOCK_SIZE -> compressedBlockSize;
            default -> throw new IllegalArgumentException("not a pixel store pname: 0x" + Integer.toHexString(pname));
        };
    }

    public static void applyDiff(PixelStoreState from, PixelStoreState to, boolean pack) {
        if (from == to) return;
        if (from.alignment != to.alignment) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_ALIGNMENT : GL11.GL_UNPACK_ALIGNMENT, to.alignment);
        if (from.rowLength != to.rowLength) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_ROW_LENGTH : GL11.GL_UNPACK_ROW_LENGTH, to.rowLength);
        if (from.skipRows != to.skipRows) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_SKIP_ROWS : GL11.GL_UNPACK_SKIP_ROWS, to.skipRows);
        if (from.skipPixels != to.skipPixels) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_SKIP_PIXELS : GL11.GL_UNPACK_SKIP_PIXELS, to.skipPixels);
        if (from.imageHeight != to.imageHeight) RENDER_BACKEND.pixelStorei(pack ? GL12.GL_PACK_IMAGE_HEIGHT : GL12.GL_UNPACK_IMAGE_HEIGHT, to.imageHeight);
        if (from.skipImages != to.skipImages) RENDER_BACKEND.pixelStorei(pack ? GL12.GL_PACK_SKIP_IMAGES : GL12.GL_UNPACK_SKIP_IMAGES, to.skipImages);
        if (from.swapBytes != to.swapBytes) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_SWAP_BYTES : GL11.GL_UNPACK_SWAP_BYTES, to.swapBytes ? 1 : 0);
        if (from.lsbFirst != to.lsbFirst) RENDER_BACKEND.pixelStorei(pack ? GL11.GL_PACK_LSB_FIRST : GL11.GL_UNPACK_LSB_FIRST, to.lsbFirst ? 1 : 0);
        if (from.compressedBlockWidth != to.compressedBlockWidth) RENDER_BACKEND.pixelStorei(pack ? GL42.GL_PACK_COMPRESSED_BLOCK_WIDTH : GL42.GL_UNPACK_COMPRESSED_BLOCK_WIDTH, to.compressedBlockWidth);
        if (from.compressedBlockHeight != to.compressedBlockHeight) RENDER_BACKEND.pixelStorei(pack ? GL42.GL_PACK_COMPRESSED_BLOCK_HEIGHT : GL42.GL_UNPACK_COMPRESSED_BLOCK_HEIGHT, to.compressedBlockHeight);
        if (from.compressedBlockDepth != to.compressedBlockDepth) RENDER_BACKEND.pixelStorei(pack ? GL42.GL_PACK_COMPRESSED_BLOCK_DEPTH : GL42.GL_UNPACK_COMPRESSED_BLOCK_DEPTH, to.compressedBlockDepth);
        if (from.compressedBlockSize != to.compressedBlockSize) RENDER_BACKEND.pixelStorei(pack ? GL42.GL_PACK_COMPRESSED_BLOCK_SIZE : GL42.GL_UNPACK_COMPRESSED_BLOCK_SIZE, to.compressedBlockSize);
    }
}
