package com.gtnewhorizons.angelica.rendering;

import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;

public final class ImagePixels {
    private ImagePixels() {}

    public static boolean read(BufferedImage image, int x, int y, int width, int height, int[] out, int offset, int stride) {
        if (!(image.getColorModel() instanceof ComponentColorModel colors) || colors.getTransferType() != DataBuffer.TYPE_BYTE || colors.isAlphaPremultiplied() || !colors.getColorSpace().isCS_sRGB()) return false;
        final int bands = colors.getNumComponents();
        if (colors.getPixelSize() != bands * 8) return false;

        final Raster raster = image.getRaster();
        final byte[] row = new byte[width * bands];
        for (int j = 0; j < height; j++) {
            raster.getDataElements(x, y + j, width, 1, row);
            for (int i = 0, from = 0, to = offset + j * stride; i < width; i++, from += bands, to++) {
                final int alpha = bands == 4 ? row[from + 3] << 24 : 0xFF000000;
                out[to] = alpha | (row[from] & 0xFF) << 16 | (row[from + 1] & 0xFF) << 8 | row[from + 2] & 0xFF;
            }
        }
        return true;
    }
}
