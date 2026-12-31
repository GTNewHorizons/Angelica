package com.gtnewhorizons.angelica.vulkan.resource;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;

public final class FramebufferCompleteness {

    @Accessors(fluent = true)
    @Getter
    public enum Status {
        COMPLETE(GL30.GL_FRAMEBUFFER_COMPLETE),
        INCOMPLETE_ATTACHMENT(GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT),
        INCOMPLETE_MISSING_ATTACHMENT(GL30.GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT),
        UNSUPPORTED(GL30.GL_FRAMEBUFFER_UNSUPPORTED),
        UNSUPPORTED_FORMAT(GL30.GL_FRAMEBUFFER_UNSUPPORTED);

        private final int gl;

        Status(int gl) {
            this.gl = gl;
        }
    }

    public static final class Point {
        public boolean attached;
        public boolean defined;
        public int target;
        public int layer;
        public boolean layered;
        public boolean mipmapIncomplete;
        public int width;
        public int height;
        public int layers;
        public FormatInfo format;
        public int usage;
    }

    public static final class Extent {
        public int width;
        public int height;
    }

    private static final int DEPTH = -2;
    private static final int STENCIL = -1;

    private FramebufferCompleteness() {}

    public static Status evaluate(Point depth, Point stencil, boolean sameDepthStencil, Point[] colors, Extent out) {
        int attached = 0;
        int width = Integer.MAX_VALUE;
        int height = Integer.MAX_VALUE;
        for (int i = DEPTH; i < colors.length; i++) {
            final Point p = point(depth, stencil, colors, i);
            if (!p.attached) continue;
            if (incomplete(p, i)) return Status.INCOMPLETE_ATTACHMENT;
            if (p.layered) return Status.UNSUPPORTED;
            attached++;
            width = Math.min(width, p.width);
            height = Math.min(height, p.height);
        }
        if (attached == 0) return Status.INCOMPLETE_MISSING_ATTACHMENT;

        if (depth.attached && stencil.attached && !sameDepthStencil) return Status.UNSUPPORTED;
        for (int i = DEPTH; i < colors.length; i++) {
            final Point p = point(depth, stencil, colors, i);
            final int needed = i < 0 ? VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
            if (p.attached && (p.usage & needed) == 0) return Status.UNSUPPORTED_FORMAT;
        }

        out.width = width;
        out.height = height;
        return Status.COMPLETE;
    }

    private static Point point(Point depth, Point stencil, Point[] colors, int index) {
        return switch (index) {
            case DEPTH -> depth;
            case STENCIL -> stencil;
            default -> colors[index];
        };
    }

    private static boolean incomplete(Point p, int index) {
        if (!p.defined || p.mipmapIncomplete || p.width < 1 || p.height < 1) return true;
        if (p.layer >= p.layers) return true;
        if (index == DEPTH) return !p.format.hasDepth();
        if (index == STENCIL) return !p.format.hasStencil();
        return !p.format.isColor() || isLegacyBase(p.format.baseFormat());
    }

    private static boolean isLegacyBase(int baseFormat) {
        return baseFormat == GL11.GL_ALPHA || baseFormat == GL11.GL_LUMINANCE || baseFormat == GL11.GL_LUMINANCE_ALPHA || baseFormat == GL11.GL_INTENSITY;
    }
}
