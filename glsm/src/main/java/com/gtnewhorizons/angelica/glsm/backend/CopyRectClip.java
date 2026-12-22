package com.gtnewhorizons.angelica.glsm.backend;

public final class CopyRectClip {

    public static final class Rect {
        public int srcX, srcY, dstX, dstY, width, height;
    }

    private CopyRectClip() {}

    public static boolean clip(int srcX, int srcY, int dstX, int dstY, int width, int height,
        int srcWidth, int srcHeight, int dstWidth, int dstHeight, Rect out) {
        int sx = srcX;
        int sy = srcY;
        int dx = dstX;
        int dy = dstY;
        int w = width;
        int h = height;
        if (sx < 0) {
            w += sx;
            dx -= sx;
            sx = 0;
        }
        if (sy < 0) {
            h += sy;
            dy -= sy;
            sy = 0;
        }
        if (dx < 0) {
            w += dx;
            sx -= dx;
            dx = 0;
        }
        if (dy < 0) {
            h += dy;
            sy -= dy;
            dy = 0;
        }
        if (srcWidth > 0 && sx + w > srcWidth) w = srcWidth - sx;
        if (srcHeight > 0 && sy + h > srcHeight) h = srcHeight - sy;
        if (dstWidth > 0 && dx + w > dstWidth) w = dstWidth - dx;
        if (dstHeight > 0 && dy + h > dstHeight) h = dstHeight - dy;
        if (w <= 0 || h <= 0) return false;
        out.srcX = sx;
        out.srcY = sy;
        out.dstX = dx;
        out.dstY = dy;
        out.width = w;
        out.height = h;
        return true;
    }
}
