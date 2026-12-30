package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;

public final class PipelineState {

    public static final int MAX_SLOTS = GLStateManager.MAX_DRAW_BUFFERS;

    static final int DST_COLOR_SHIFT = 5;
    static final int SRC_ALPHA_SHIFT = 10;
    static final int DST_ALPHA_SHIFT = 15;
    static final int COLOR_OP_SHIFT = 20;
    static final int ALPHA_OP_SHIFT = 23;
    static final int FACTOR_MASK = 0x1F;
    static final int OP_MASK = 7;
    private static final int BLEND_ENABLE = 1 << 26;

    public ProgramStages stages;
    public @Nullable VertexInputLayout vertexInput;

    public int topologyClass = Topology.CLASS_TRIANGLE;
    public int polygonMode = VK10.VK_POLYGON_MODE_FILL;
    public int lineMode;
    public boolean depthClamp;
    public boolean provokingLast;
    public boolean negativeOneToOne;
    public float pointSize;
    public int disabledClipPlanes;

    public Formats formats;

    public final int[] blend = new int[MAX_SLOTS];
    public final int[] writeMask = new int[MAX_SLOTS];
    public boolean logicOpEnable;
    public int logicOp;

    public static int blend(int srcColor, int dstColor, int colorOp, int srcAlpha, int dstAlpha, int alphaOp) {
        return BLEND_ENABLE | srcColor | dstColor << DST_COLOR_SHIFT | srcAlpha << SRC_ALPHA_SHIFT | dstAlpha << DST_ALPHA_SHIFT | colorOp << COLOR_OP_SHIFT | alphaOp << ALPHA_OP_SHIFT;
    }
}
