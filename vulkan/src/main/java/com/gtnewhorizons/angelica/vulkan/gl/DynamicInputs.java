package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.glsm.backend.ScissorClamp;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.StencilStateStack;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.Topology;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.vulkan.VK10;

import static com.gtnewhorizons.angelica.vulkan.pipeline.ClearPlan.STENCIL_BITS;

@Accessors(fluent = true)
final class DynamicInputs {

    private static final int VIEWPORT = 1 << GLContextState.GEN_VIEWPORT | 1 << GLContextState.GEN_DEPTH;
    private static final int RASTER = 1 << GLContextState.GEN_RASTER;
    private static final int BLEND = 1 << GLContextState.GEN_BLEND;
    private static final int DEPTH_STENCIL = 1 << GLContextState.GEN_DEPTH | 1 << GLContextState.GEN_STENCIL;

    private final VkCaps caps;
    private final float maxWidth;
    private final float maxHeight;
    private final float bounds;
    private @Nullable RenderTargets targets;
    private boolean upperLeft;
    private boolean lines;
    private boolean triangles;
    private int topology = -1;
    private boolean restart;
    @Getter(AccessLevel.PACKAGE) private int depthStencilWrites;
    private final int[] scissor = new int[4];

    DynamicInputs(VkCaps caps) {
        this.caps = caps;
        maxWidth = caps.limits().maxViewportWidth();
        maxHeight = caps.limits().maxViewportHeight();
        bounds = 2f * Math.max(maxWidth, maxHeight);
    }

    static int depthStencilWrites(GLContextState c, RenderTargets t) {
        if (c.rasterizerDiscard.isEnabled()) return 0;
        int writes = 0;
        if (t.depth != null && c.depthTest.isEnabled() && c.depthState.isEnabled()) writes |= VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        if (t.stencil != null && c.stencilTest.isEnabled() && writesStencil(c.stencilState)) writes |= VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        return writes;
    }

    static boolean stencilCounts(GLContextState c) {
        final StencilStateStack s = c.stencilState;
        return c.stencilTest.isEnabled() && (s.getFuncFront() != GL11.GL_ALWAYS || s.getFuncBack() != GL11.GL_ALWAYS || writesStencil(s));
    }

    private static boolean writesStencil(StencilStateStack s) {
        return (s.getWriteMaskFront() & STENCIL_BITS) != 0 && !keeps(s.getFailOpFront(), s.getZFailOpFront(), s.getZPassOpFront()) || (s.getWriteMaskBack() & STENCIL_BITS) != 0 && !keeps(s.getFailOpBack(), s.getZFailOpBack(), s.getZPassOpBack());
    }

    private static boolean keeps(int fail, int depthFail, int pass) {
        return fail == GL11.GL_KEEP && depthFail == GL11.GL_KEEP && pass == GL11.GL_KEEP;
    }

    void update(int moved, GLContextState c, PipelineState s, RenderTargets t, int topology, int indexType, DynamicValues out) {
        final boolean newTargets = t != targets;
        targets = t;

        final boolean upperLeft = c.clipControl.getInt(0) == GL20.GL_UPPER_LEFT;
        if (newTargets || upperLeft != this.upperLeft || (moved & VIEWPORT) != 0) {
            this.upperLeft = upperLeft;
            viewport(c, t, out);
        }
        final int raster = PipelineInputs.rasterClass(s);
        final boolean drawsLines = PipelineInputs.drawsLines(s, raster);
        final boolean drawsTriangles = raster == Topology.CLASS_TRIANGLE;
        if (drawsLines != lines || drawsTriangles != triangles || (moved & RASTER) != 0) {
            lines = drawsLines;
            triangles = drawsTriangles;
            raster(c, out);
        }
        if ((moved & BLEND) != 0) {
            final BlendStateStack blend = c.blendState;
            out.blendConstants(blend.getBlendColorR(), blend.getBlendColorG(), blend.getBlendColorB(), blend.getBlendColorA());
        }
        if (newTargets || (moved & (DEPTH_STENCIL | RASTER)) != 0) {
            depthStencilWrites = depthStencilWrites(c, t);
            depthStencil(c, t, depthStencilWrites, out);
        }
        final boolean restarts = indexType != 0 && c.restartActive(indexType) && restarts(topology);
        if (topology != this.topology || restarts != restart) {
            this.topology = topology;
            restart = restarts;
            out.topology(topology);
            out.primitiveRestart(restarts);
        }
    }

    private boolean restarts(int topology) {
        return switch (topology) {
            case VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN,
                 VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP_WITH_ADJACENCY, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP_WITH_ADJACENCY -> true;
            default -> {
                final boolean restarts = caps.has(DeviceFeature.PRIMITIVE_TOPOLOGY_LIST_RESTART);
                if (!restarts) Approximation.LIST_RESTART.report();
                yield restarts;
            }
        };
    }

    private void viewport(GLContextState c, RenderTargets t, DynamicValues out) {
        final float width = Math.min(IssuedState.viewport(c, 0, 2), maxWidth);
        final float height = Math.min(IssuedState.viewport(c, 0, 3), maxHeight);
        final float near = (float) IssuedState.depthRange(c, 0, false);
        final float far = (float) IssuedState.depthRange(c, 0, true);
        if (width <= 0f || height <= 0f) {
            out.viewport(0f, 0f, 1f, 1f, near, far);
            out.scissor(0, 0, 0, 0);
            return;
        }
        final float x = clamp(IssuedState.viewport(c, 0, 0), width);
        final float y = clamp(IssuedState.viewport(c, 0, 1), height);
        out.viewport(x, upperLeft ? y + height : y, width, upperLeft ? -height : height, near, far);
        scissor(c, t, out);
    }

    private float clamp(float start, float size) {
        return Math.max(-bounds, Math.min(start, bounds - 1f - size));
    }

    private void scissor(GLContextState c, RenderTargets t, DynamicValues out) {
        if (!IssuedState.scissorEnabled(c, 0)) {
            out.scissor(0, 0, t.width, t.height);
            return;
        }
        ScissorClamp.clamp(IssuedState.scissor(c, 0, 0), IssuedState.scissor(c, 0, 1), IssuedState.scissor(c, 0, 2), IssuedState.scissor(c, 0, 3), t.width, t.height, scissor);
        out.scissor(scissor[ScissorClamp.X], scissor[ScissorClamp.Y], scissor[ScissorClamp.W], scissor[ScissorClamp.H]);
    }

    private void raster(GLContextState c, DynamicValues out) {
        final PolygonStateStack polygon = c.polygonState;
        final int face = GlToVk.frontFace(polygon.getFrontFace());
        out.cull(GlToVk.cullMode(c.cullState.isEnabled(), polygon.getCullFaceMode()), upperLeft ? VK10.VK_FRONT_FACE_CLOCKWISE - face : face);
        out.rasterizerDiscard(c.rasterizerDiscard.isEnabled());
        out.depthBias(triangles && biased(c), polygon.getOffsetUnits() * 2f, polygon.getOffsetClamp(), polygon.getOffsetFactor());
        if (!lines) return;
        final float width = c.lineState.getWidth();
        if (width > caps.lineWidthMax()) Approximation.LINE_WIDTH.report();
        out.lineWidth(Math.clamp(width, caps.lineWidthMin(), caps.lineWidthMax()));
    }

    private static boolean biased(GLContextState c) {
        return switch (PipelineInputs.glPolygonMode(c)) {
            case GL11.GL_POINT -> c.polygonOffsetPointState.isEnabled();
            case GL11.GL_LINE -> c.polygonOffsetLineState.isEnabled();
            default -> c.polygonOffsetFillState.isEnabled();
        };
    }

    private static void depthStencil(GLContextState c, RenderTargets t, int writes, DynamicValues out) {
        out.depth(t.depth != null && c.depthTest.isEnabled(), (writes & VK10.VK_IMAGE_ASPECT_DEPTH_BIT) != 0, GlToVk.compareOp(c.depthState.getFunc()));
        final boolean test = t.stencil != null && c.stencilTest.isEnabled();
        out.stencilTest(test);
        if (!test) return;
        final StencilStateStack s = c.stencilState;
        final int written = (writes & VK10.VK_IMAGE_ASPECT_STENCIL_BIT) != 0 ? STENCIL_BITS : 0;
        out.stencil(0, GlToVk.stencilOp(s.getFailOpFront()), GlToVk.stencilOp(s.getZPassOpFront()), GlToVk.stencilOp(s.getZFailOpFront()), GlToVk.compareOp(s.getFuncFront()),
            s.getValueMaskFront() & STENCIL_BITS, s.getWriteMaskFront() & written, reference(s.getRefFront()));
        out.stencil(1, GlToVk.stencilOp(s.getFailOpBack()), GlToVk.stencilOp(s.getZPassOpBack()), GlToVk.stencilOp(s.getZFailOpBack()), GlToVk.compareOp(s.getFuncBack()),
            s.getValueMaskBack() & STENCIL_BITS, s.getWriteMaskBack() & written, reference(s.getRefBack()));
    }

    private static int reference(int gl) {
        return Math.clamp(gl, 0, STENCIL_BITS);
    }
}
