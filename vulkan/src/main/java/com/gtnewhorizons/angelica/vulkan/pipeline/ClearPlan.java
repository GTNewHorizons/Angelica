package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.backend.ScissorClamp;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.GlSizes;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
public final class ClearPlan {

    public enum Result {
        DONE,
        NEEDS_DRAW,
        TARGETS_REPLACED
    }

    static final int DEPTH = 1 << PipelineState.MAX_SLOTS;
    static final int STENCIL = DEPTH << 1;
    static final int DEPTH_STENCIL = DEPTH | STENCIL;

    public static final int STENCIL_BITS = 0xFF;

    @Getter private RenderTargets targets;
    private final int[] rect = new int[4];
    private boolean empty;
    private int clears;
    private int masked;
    final int[] colors = new int[PipelineState.MAX_SLOTS * 4];
    private final int[] colorMasks = new int[PipelineState.MAX_SLOTS];
    @Getter private float depth;
    @Getter private int stencil;
    @Getter private int stencilMask;

    private final int[] given = new int[4];
    private final int[] stored = new int[4];

    public void begin(RenderTargets targets) {
        this.targets = targets;
        clears = 0;
        masked = 0;
        scissor(0, 0, targets.width, targets.height);
    }

    public void scissor(int x, int y, int width, int height) {
        empty = !ScissorClamp.clamp(x, y, width, height, targets.width, targets.height, rect);
    }

    public void color(int slot, FormatInfo format, float red, float green, float blue, float alpha, int vkWriteMask) {
        if (slot >= targets.formats.colorCount() || targets.color(slot) == null) return;
        given[0] = Float.floatToRawIntBits(red);
        given[1] = Float.floatToRawIntBits(green);
        given[2] = Float.floatToRawIntBits(blue);
        given[3] = Float.floatToRawIntBits(alpha);
        format.storageColor(given, stored);
        System.arraycopy(stored, 0, colors, slot * 4, 4);
        select(slot, format, vkWriteMask);
    }

    private void select(int slot, FormatInfo format, int vkWriteMask) {
        final int components = components(format.sizes());
        final int written = vkWriteMask & components;
        final int bit = 1 << slot;
        clears &= ~bit;
        masked &= ~bit;
        colorMasks[slot] = vkWriteMask;
        if (written == components) clears |= bit;
        else if (written != 0) masked |= bit;
    }

    private static int components(GlSizes sizes) {
        final boolean gray = sizes.luminance() != 0 || sizes.intensity() != 0;
        return GlToVk.colorWriteMask(sizes.red() != 0 || gray, sizes.green() != 0, sizes.blue() != 0, sizes.alpha() != 0);
    }

    public void depth(float value, boolean depthMask) {
        clears &= ~DEPTH;
        if (!depthMask || targets.depth == null) return;
        depth = value > 0f ? Math.min(value, 1f) : 0f;
        clears |= DEPTH;
    }

    public void stencil(int value, int frontWriteMask) {
        clears &= ~STENCIL;
        masked &= ~STENCIL;
        final int written = frontWriteMask & STENCIL_BITS;
        if (written == 0 || targets.stencil == null) return;
        stencil = value & STENCIL_BITS;
        stencilMask = written;
        if (written == STENCIL_BITS) clears |= STENCIL;
        else masked |= STENCIL;
    }

    int clears() {
        return empty ? 0 : clears;
    }

    boolean needsDraw() {
        return !empty && masked != 0;
    }

    boolean foldable() {
        return targets.oneSize && rect[ScissorClamp.X] == 0 && rect[ScissorClamp.Y] == 0 && rect[ScissorClamp.W] == targets.width && rect[ScissorClamp.H] == targets.height;
    }

    public int colorsToDraw() {
        return masked & ~DEPTH_STENCIL;
    }

    public boolean drawsStencil() {
        return (masked & STENCIL) != 0;
    }

    public int colorMask(int slot) {
        return colorMasks[slot];
    }

    public int x() {
        return rect[ScissorClamp.X];
    }

    public int y() {
        return rect[ScissorClamp.Y];
    }

    public int width() {
        return rect[ScissorClamp.W];
    }

    public int height() {
        return rect[ScissorClamp.H];
    }

    public int colorBits(int slot, int component) {
        return colors[slot * 4 + component];
    }
}
