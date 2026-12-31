package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.backend.ScissorClamp;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

@Accessors(fluent = true)
public final class BlitRect {

    public enum Path {
        NOTHING,
        COPY,
        BLIT,
        DRAW,
        INVALID_OPERATION
    }

    public int dstX0, dstY0, dstX1, dstY1;
    public double srcX0, srcY0, srcX1, srcY1;

    private final int[] scissor = new int[4];
    @Getter private boolean empty = true;
    private boolean exact;
    private boolean scaled;
    private boolean mirrored;

    private int low;
    private int high;
    private double from;
    private double to;

    public void set(int sx0, int sy0, int sx1, int sy1, int dx0, int dy0, int dx1, int dy1, int readWidth, int readHeight, int drawWidth, int drawHeight, boolean scissorTest, int scissorX, int scissorY, int scissorWidth, int scissorHeight) {
        scaled = Math.abs((long) sx1 - sx0) != Math.abs((long) dx1 - dx0) || Math.abs((long) sy1 - sy0) != Math.abs((long) dy1 - dy0);
        mirrored = (sx1 < sx0) != (dx1 < dx0) || (sy1 < sy0) != (dy1 < dy0);
        empty = true;
        if (drawWidth <= 0 || drawHeight <= 0) return;
        if (!ScissorClamp.clamp(scissorTest ? scissorX : 0, scissorTest ? scissorY : 0, scissorTest ? scissorWidth : drawWidth, scissorTest ? scissorHeight : drawHeight, drawWidth, drawHeight, scissor)) return;

        exact = true;
        if (!axis(sx0, sx1, dx0, dx1, readWidth, scissor[ScissorClamp.X], scissor[ScissorClamp.X] + scissor[ScissorClamp.W])) return;
        dstX0 = low;
        dstX1 = high;
        srcX0 = from;
        srcX1 = to;
        if (!axis(sy0, sy1, dy0, dy1, readHeight, scissor[ScissorClamp.Y], scissor[ScissorClamp.Y] + scissor[ScissorClamp.H])) return;
        dstY0 = low;
        dstY1 = high;
        srcY0 = from;
        srcY1 = to;
        empty = false;
    }

    private boolean axis(long s0, long s1, long d0, long d1, int size, int clipLow, int clipHigh) {
        if (d0 > d1) {
            long swap = d0;
            d0 = d1;
            d1 = swap;
            swap = s0;
            s0 = s1;
            s1 = swap;
        }
        final long ds = s1 - s0;
        final long dd = d1 - d0;
        if (ds == 0 || dd == 0 || size <= 0) return false;
        final long first;
        final long last;
        if (ds > 0) {
            first = -Math.floorDiv(2 * dd * s0, ds);
            last = -Math.floorDiv(-2 * dd * (size - s0), ds) - 1;
        } else {
            first = Math.floorDiv(2 * dd * (s0 - size), -ds) + 1;
            last = Math.floorDiv(2 * dd * s0, -ds);
        }
        final long begin = Math.max(Math.max(d0, clipLow), Math.floorDiv(first + 2 * d0, 2));
        final long end = Math.min(Math.min(d1, clipHigh), Math.floorDiv(last + 2 * d0 + 1, 2));
        if (begin >= end) return false;
        low = (int) begin;
        high = (int) end;
        from = edge(s0, ds, dd, begin - d0, size);
        to = edge(s0, ds, dd, end - d0, size);
        return true;
    }

    private double edge(long s0, long ds, long dd, long offset, int size) {
        final long product = offset * ds;
        final double position = s0 + (double) product / dd;
        if (product % dd != 0 || position < 0 || position > size) exact = false;
        return position;
    }

    public boolean isPlainCopy() {
        return exact && !scaled && !mirrored;
    }

    public Path path(FormatInfo src, FormatInfo dst, int aspect, int filter, boolean framebufferSrgb, boolean sameSubresource) {
        final boolean color = aspect == GL11.GL_COLOR_BUFFER_BIT;
        final boolean linear = filter == GL11.GL_LINEAR;
        if (color ? !colorCompatible(src, dst, linear) : linear || !depthStencilCompatible(src, dst, aspect)) return Path.INVALID_OPERATION;
        if (empty) return Path.NOTHING;
        if (sameSubresource && overlaps()) return Path.DRAW;

        final boolean sameFormat = src.vkFormat() == dst.vkFormat();
        final boolean fixup = color && (dst.hasPaddedAlpha() && !src.hasPaddedAlpha() || dst.numeric() != dst.glNumeric() && src.glNumeric() != dst.glNumeric());
        final boolean sameBits = sameFormat || color && !framebufferSrgb && FormatInfo.linearVkFormat(src.vkFormat()) == FormatInfo.linearVkFormat(dst.vkFormat());
        if (isPlainCopy() && sameBits && !fixup) return Path.COPY;
        final boolean wrongSpace = !framebufferSrgb && (src.isSrgb() || dst.isSrgb()) && (linear || src.isSrgb() != dst.isSrgb());
        if (!exact || !color && !sameFormat || fixup || wrongSpace) return Path.DRAW;
        final boolean blittable = (src.features() & VK10.VK_FORMAT_FEATURE_BLIT_SRC_BIT) != 0 && (dst.features() & VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT) != 0;
        return blittable && (!linear || src.filterable()) ? Path.BLIT : Path.DRAW;
    }

    private static boolean colorCompatible(FormatInfo src, FormatInfo dst, boolean linear) {
        final FormatInfo.NumericType from = src.glNumeric();
        final FormatInfo.NumericType to = dst.glNumeric();
        if (from.isInteger() || to.isInteger()) return from == to && !linear;
        return true;
    }

    private static boolean depthStencilCompatible(FormatInfo src, FormatInfo dst, int aspect) {
        final boolean sameDepth = src.sizes().depth() == dst.sizes().depth() && src.glNumeric() == dst.glNumeric();
        final boolean sameStencil = src.sizes().stencil() == dst.sizes().stencil();
        if (aspect == GL11.GL_DEPTH_BUFFER_BIT) return sameDepth && (sameStencil || !src.hasStencil() || !dst.hasStencil());
        return sameStencil && (sameDepth || !src.hasDepth() || !dst.hasDepth());
    }

    private boolean overlaps() {
        return Math.min(srcX0, srcX1) < dstX1 && Math.max(srcX0, srcX1) > dstX0 && Math.min(srcY0, srcY1) < dstY1 && Math.max(srcY0, srcY1) > dstY0;
    }
}
