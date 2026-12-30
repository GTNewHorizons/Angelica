package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;

public final class RenderTargets {

    public record Attachment(TrackedImage image, @Nullable TrackedVersion version, SubresourceRange range, int slice, long view, int format) {}

    public final @Nullable Attachment depth;
    public final @Nullable Attachment stencil;
    public final int width;
    public final int height;
    public final boolean oneSize;
    public final Formats formats;
    private final Attachment[] colors;

    public RenderTargets(@Nullable Attachment[] colorsByDrawSlot, @Nullable Attachment depth, @Nullable Attachment stencil, int width, int height, boolean oneSize) {
        if (colorsByDrawSlot.length > PipelineState.MAX_SLOTS) throw new IllegalArgumentException(colorsByDrawSlot.length + " color attachments");
        this.colors = colorsByDrawSlot.clone();
        this.depth = depth;
        this.stencil = stencil;
        this.width = width;
        this.height = height;
        this.oneSize = oneSize;
        final int[] colorFormats = new int[colors.length];
        for (int i = 0; i < colors.length; i++) {
            colorFormats[i] = format(colors[i]);
        }
        this.formats = Formats.of(colorFormats, format(depth), format(stencil));
    }

    private static int format(@Nullable Attachment attachment) {
        return attachment == null ? VK10.VK_FORMAT_UNDEFINED : attachment.format;
    }

    public @Nullable Attachment color(int slot) {
        return colors[slot];
    }

    public @Nullable Attachment depthStencil() {
        return depth != null ? depth : stencil;
    }
}
