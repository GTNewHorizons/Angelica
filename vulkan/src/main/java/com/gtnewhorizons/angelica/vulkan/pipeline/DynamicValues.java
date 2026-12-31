package com.gtnewhorizons.angelica.vulkan.pipeline;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

public final class DynamicValues {

    static final int VIEWPORT_VALUES = 6;
    static final int SCISSOR_VALUES = 4;

    enum Group {
        VIEWPORT(null, VIEWPORT_VALUES, VK13.VK_DYNAMIC_STATE_VIEWPORT_WITH_COUNT),
        SCISSOR(VIEWPORT, SCISSOR_VALUES, VK13.VK_DYNAMIC_STATE_SCISSOR_WITH_COUNT),
        LINE_WIDTH(SCISSOR, 1, VK10.VK_DYNAMIC_STATE_LINE_WIDTH),
        DEPTH_BIAS(LINE_WIDTH, 3, VK10.VK_DYNAMIC_STATE_DEPTH_BIAS),
        DEPTH_BIAS_ENABLE(DEPTH_BIAS, 1, VK13.VK_DYNAMIC_STATE_DEPTH_BIAS_ENABLE),
        BLEND_CONSTANTS(DEPTH_BIAS_ENABLE, 4, VK10.VK_DYNAMIC_STATE_BLEND_CONSTANTS),
        STENCIL_COMPARE_MASK(BLEND_CONSTANTS, 2, VK10.VK_DYNAMIC_STATE_STENCIL_COMPARE_MASK),
        STENCIL_WRITE_MASK(STENCIL_COMPARE_MASK, 2, VK10.VK_DYNAMIC_STATE_STENCIL_WRITE_MASK),
        STENCIL_REFERENCE(STENCIL_WRITE_MASK, 2, VK10.VK_DYNAMIC_STATE_STENCIL_REFERENCE),
        STENCIL_TEST(STENCIL_REFERENCE, 1, VK13.VK_DYNAMIC_STATE_STENCIL_TEST_ENABLE),
        STENCIL_OP(STENCIL_TEST, 8, VK13.VK_DYNAMIC_STATE_STENCIL_OP),
        CULL_MODE(STENCIL_OP, 1, VK13.VK_DYNAMIC_STATE_CULL_MODE),
        FRONT_FACE(CULL_MODE, 1, VK13.VK_DYNAMIC_STATE_FRONT_FACE),
        TOPOLOGY(FRONT_FACE, 1, VK13.VK_DYNAMIC_STATE_PRIMITIVE_TOPOLOGY),
        DEPTH_TEST(TOPOLOGY, 1, VK13.VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE),
        DEPTH_WRITE(DEPTH_TEST, 1, VK13.VK_DYNAMIC_STATE_DEPTH_WRITE_ENABLE),
        DEPTH_COMPARE(DEPTH_WRITE, 1, VK13.VK_DYNAMIC_STATE_DEPTH_COMPARE_OP),
        RASTERIZER_DISCARD(DEPTH_COMPARE, 1, VK13.VK_DYNAMIC_STATE_RASTERIZER_DISCARD_ENABLE),
        PRIMITIVE_RESTART(RASTERIZER_DISCARD, 1, VK13.VK_DYNAMIC_STATE_PRIMITIVE_RESTART_ENABLE);

        final int offset;
        final int length;
        final int vkState;

        Group(@Nullable Group previous, int length, int vkState) {
            this.offset = previous == null ? 0 : previous.offset + previous.length;
            this.length = length;
            this.vkState = vkState;
        }
    }

    private static final Group[] GROUPS = Group.values();
    static final int WORDS = Group.PRIMITIVE_RESTART.offset + Group.PRIMITIVE_RESTART.length;
    static final Group[] GROUP_OF_WORD = new Group[WORDS];

    static {
        for (Group g : GROUPS) {
            for (int i = 0; i < g.length; i++) {
                GROUP_OF_WORD[g.offset + i] = g;
            }
        }
    }

    static final long UNSET = -1L;

    final long[] words = new long[WORDS];
    int revision;

    public DynamicValues() {
        put(Group.LINE_WIDTH, 0, 1f);
    }

    public static int[] states(@Nullable VertexInputLayout layout) {
        final IntArrayList states = new IntArrayList(GROUPS.length + 1);
        for (Group g : GROUPS) {
            states.add(g.vkState);
        }
        if (layout != null && !layout.bindings().isEmpty()) states.add(VK13.VK_DYNAMIC_STATE_VERTEX_INPUT_BINDING_STRIDE);
        return states.toIntArray();
    }

    private void put(Group g, int i, int value) {
        final int word = g.offset + i;
        final long extended = Integer.toUnsignedLong(value);
        if (words[word] == extended) return;
        words[word] = extended;
        revision++;
    }

    private void put(Group g, int i, float value) {
        put(g, i, Float.floatToRawIntBits(value));
    }

    private void put(Group g, boolean value) {
        put(g, 0, value ? VK10.VK_TRUE : VK10.VK_FALSE);
    }

    int value(Group g, int i) {
        return (int) words[g.offset + i];
    }

    float floatValue(Group g, int i) {
        return Float.intBitsToFloat(value(g, i));
    }

    public void viewport(float x, float y, float width, float height, float minDepth, float maxDepth) {
        put(Group.VIEWPORT, 0, x);
        put(Group.VIEWPORT, 1, y);
        put(Group.VIEWPORT, 2, width);
        put(Group.VIEWPORT, 3, height);
        put(Group.VIEWPORT, 4, minDepth);
        put(Group.VIEWPORT, 5, maxDepth);
    }

    public void scissor(int x, int y, int width, int height) {
        put(Group.SCISSOR, 0, x);
        put(Group.SCISSOR, 1, y);
        put(Group.SCISSOR, 2, width);
        put(Group.SCISSOR, 3, height);
    }

    public void lineWidth(float width) {
        put(Group.LINE_WIDTH, 0, width);
    }

    public void depthBias(boolean enable, float constant, float clamp, float slope) {
        put(Group.DEPTH_BIAS_ENABLE, enable);
        put(Group.DEPTH_BIAS, 0, constant);
        put(Group.DEPTH_BIAS, 1, clamp);
        put(Group.DEPTH_BIAS, 2, slope);
    }

    public void blendConstants(float r, float g, float b, float a) {
        put(Group.BLEND_CONSTANTS, 0, r);
        put(Group.BLEND_CONSTANTS, 1, g);
        put(Group.BLEND_CONSTANTS, 2, b);
        put(Group.BLEND_CONSTANTS, 3, a);
    }

    public void stencilTest(boolean enable) {
        put(Group.STENCIL_TEST, enable);
    }

    public void stencil(int face, int failOp, int passOp, int depthFailOp, int compareOp, int compareMask, int writeMask, int reference) {
        put(Group.STENCIL_OP, face * 4, failOp);
        put(Group.STENCIL_OP, face * 4 + 1, passOp);
        put(Group.STENCIL_OP, face * 4 + 2, depthFailOp);
        put(Group.STENCIL_OP, face * 4 + 3, compareOp);
        put(Group.STENCIL_COMPARE_MASK, face, compareMask);
        put(Group.STENCIL_WRITE_MASK, face, writeMask);
        put(Group.STENCIL_REFERENCE, face, reference);
    }

    public void cull(int cullMode, int frontFace) {
        put(Group.CULL_MODE, 0, cullMode);
        put(Group.FRONT_FACE, 0, frontFace);
    }

    public void topology(int vkTopology) {
        put(Group.TOPOLOGY, 0, vkTopology);
    }

    public void depth(boolean test, boolean write, int compareOp) {
        put(Group.DEPTH_TEST, test);
        put(Group.DEPTH_WRITE, write);
        put(Group.DEPTH_COMPARE, 0, compareOp);
    }

    public void rasterizerDiscard(boolean enable) {
        put(Group.RASTERIZER_DISCARD, enable);
    }

    public void primitiveRestart(boolean enable) {
        put(Group.PRIMITIVE_RESTART, enable);
    }
}
