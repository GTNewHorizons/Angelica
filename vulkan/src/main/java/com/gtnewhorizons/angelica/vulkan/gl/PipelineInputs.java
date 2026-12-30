package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.stacks.PointStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.pipeline.Topology;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL45;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.VK10;

final class PipelineInputs {

    private static final int COLOR = 1 << GLContextState.GEN_BLEND | 1 << GLContextState.GEN_COLOR_MASK | 1 << GLContextState.GEN_LOGIC_OP;
    private static final int RASTER = 1 << GLContextState.GEN_RASTER | 1 << GLContextState.GEN_DEPTH;
    private static final int PROGRAM = 1 << GLContextState.GEN_SHADER;

    private final VkCaps caps;
    private final PipelineState out;
    private @Nullable RenderTargets targets;
    private int clipPlanesEnabled;
    private boolean changed;

    PipelineInputs(VkCaps caps, PipelineState out) {
        this.caps = caps;
        this.out = out;
    }

    boolean update(int moved, GLContextState c, ProgramExecutable e, RenderTargets t, int topology) {
        final ProgramStages stages = e.pipelineStages;
        final int topologyClass = Topology.topologyClass(topology);
        final boolean rebuild = stages != out.stages || t != targets || topologyClass != out.topologyClass;
        changed = rebuild;
        if (rebuild) {
            targets = t;
            out.stages = stages;
            out.formats = t.formats;
            out.topologyClass = topologyClass;
        }
        if (rebuild || (moved & RASTER) != 0) raster(c, e);
        if (rebuild || (moved & COLOR) != 0) color(c, t);
        if (rebuild || (moved & PROGRAM) != 0 || c.clipPlaneEnabledMask != clipPlanesEnabled) {
            clipPlanesEnabled = c.clipPlaneEnabledMask;
            out.disabledClipPlanes = set(out.disabledClipPlanes, ~clipMask(c, e) & stages.clipDistanceMask());
        }
        return changed;
    }

    private static int clipMask(GLContextState c, ProgramExecutable e) {
        return e.pipelineStages.traits.lastPreRaster() == ShaderType.VERTEX && e.feedsClipPlanes ? -1 : c.clipPlaneEnabledMask;
    }

    private int set(int old, int value) {
        changed |= old != value;
        return value;
    }

    private boolean set(boolean old, boolean value) {
        changed |= old != value;
        return value;
    }

    private float set(float old, float value) {
        changed |= Float.floatToRawIntBits(old) != Float.floatToRawIntBits(value);
        return value;
    }

    private void set(int[] values, int slot, int value) {
        values[slot] = set(values[slot], value);
    }

    static int rasterClass(PipelineState s) {
        return Topology.rasterClass(s.stages.traits.rasterPrimitive(), s.topologyClass);
    }

    static boolean drawsLines(PipelineState s, int raster) {
        return raster == Topology.CLASS_LINE || raster == Topology.CLASS_TRIANGLE && s.polygonMode == VK10.VK_POLYGON_MODE_LINE;
    }

    private void raster(GLContextState c, ProgramExecutable e) {
        final ProgramStages stages = out.stages;
        final int raster = rasterClass(out);
        out.polygonMode = set(out.polygonMode, raster == Topology.CLASS_TRIANGLE ? vkPolygonMode(c) : VK10.VK_POLYGON_MODE_FILL);
        out.lineMode = set(out.lineMode, drawsLines(out, raster) ? lineMode(c) : KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_DEFAULT_KHR);
        final boolean points = raster == Topology.CLASS_POINT || out.polygonMode == VK10.VK_POLYGON_MODE_POINT;
        out.pointSize = set(out.pointSize, points ? pointSize(c, stages) : 0f);
        if (points && stages.traits.readsPointCoord() && c.pointState.getSpriteCoordOrigin() == GL20.GL_UPPER_LEFT) Approximation.POINT_SPRITE_ORIGIN.report();
        out.depthClamp = set(out.depthClamp, c.depthClampState.isEnabled());
        out.provokingLast = set(out.provokingLast, provokingLast(c, e, raster));
        out.negativeOneToOne = set(out.negativeOneToOne, negativeOneToOne(c));
    }

    private boolean negativeOneToOne(GLContextState c) {
        final boolean wanted = c.clipControl.getInt(1) == GL45.GL_NEGATIVE_ONE_TO_ONE;
        if (caps.has(DeviceFeature.DEPTH_CLIP_CONTROL)) return wanted;
        if (!wanted) Approximation.CLIP_DEPTH.report();
        return false;
    }

    static int glPolygonMode(GLContextState c) {
        final PolygonStateStack polygon = c.polygonState;
        final int front = polygon.getFrontMode();
        final int back = polygon.getBackMode();
        if (!c.cullState.isEnabled()) {
            if (front != back) Approximation.TWO_POLYGON_MODES.report();
            return front;
        }
        return switch (polygon.getCullFaceMode()) {
            case GL11.GL_FRONT -> back;
            case GL11.GL_BACK -> front;
            default -> GL11.GL_FILL;
        };
    }

    private int vkPolygonMode(GLContextState c) {
        final int mode = GlToVk.polygonMode(glPolygonMode(c));
        if (mode == VK10.VK_POLYGON_MODE_FILL || caps.has(mode == VK10.VK_POLYGON_MODE_POINT ? DeviceFeature.POINT_POLYGONS : DeviceFeature.FILL_MODE_NON_SOLID)) return mode;
        Approximation.POLYGON_MODE.report();
        return VK10.VK_POLYGON_MODE_FILL;
    }

    private int lineMode(GLContextState c) {
        if (c.lineSmoothState.isEnabled()) {
            if (caps.has(DeviceFeature.SMOOTH_LINES)) return KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_RECTANGULAR_SMOOTH_KHR;
            Approximation.SMOOTH_LINES.report();
        }
        return caps.has(DeviceFeature.BRESENHAM_LINES) ? KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_BRESENHAM_KHR : KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_DEFAULT_KHR;
    }

    private float pointSize(GLContextState c, ProgramStages stages) {
        final PointStateStack point = c.pointState;
        float size = Math.max(point.getSize(), point.getMinSize());
        if (size > point.getMaxSize()) size = point.getMaxSize();
        return stages.pointSize(c.programPointSizeState.isEnabled(), Math.clamp(size, caps.pointSizeMin(), caps.pointSizeMax()));
    }

    private boolean provokingLast(GLContextState c, ProgramExecutable e, int raster) {
        if (!caps.has(DeviceFeature.PROVOKING_VERTEX_LAST)) return false;
        return raster == Topology.CLASS_POINT || !e.fragment.reflection.hasFlatInputs() || IssuedState.provokingVertex(c) == GL32.GL_LAST_VERTEX_CONVENTION;
    }

    private static FormatInfo format(Attachment color) {
        return Framebuffers.image(color).format();
    }

    private void color(GLContextState c, RenderTargets t) {
        final int written = out.stages.traits.fragmentOutputMask();
        final boolean logicOp = c.colorLogicOpState.isEnabled();
        boolean anyWrite = false;
        for (int slot = 0, slots = t.formats.colorCount(); slot < slots; slot++) {
            final Attachment color = t.color(slot);
            final FormatInfo format = color == null || (written >>> slot & 1) == 0 ? null : format(color);
            final int gl = format == null ? 0 : IssuedState.colorMask(c, slot);
            final boolean paddedAlpha = format != null && format.hasPaddedAlpha();
            final int mask = GlToVk.colorWriteMask((gl & IssuedState.MASK_RED) != 0, (gl & IssuedState.MASK_GREEN) != 0, (gl & IssuedState.MASK_BLUE) != 0, (gl & IssuedState.MASK_ALPHA) != 0 && !paddedAlpha);
            anyWrite |= mask != 0;
            if (mask != 0 && format.glComponentType() == GL31.GL_SIGNED_NORMALIZED && format.numeric() == NumericType.FLOAT) Approximation.SIGNED_TARGET.report();
            set(out.writeMask, slot, mask);
            set(out.blend, slot, mask != 0 && !logicOp && IssuedState.blendEnabled(c, slot) && blends(format) ? blend(c, slot, paddedAlpha) : 0);
        }
        final int op = c.logicOpMode.getValue();
        final boolean on = logicOp && anyWrite && op != GL11.GL_COPY && caps.has(DeviceFeature.LOGIC_OP);
        out.logicOpEnable = set(out.logicOpEnable, on);
        out.logicOp = set(out.logicOp, on ? GlToVk.logicOp(op) : 0);
    }

    private static boolean blends(FormatInfo format) {
        if (format.isInteger()) return false;
        if ((format.features() & VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT) != 0) return true;
        Approximation.BLEND_FORMAT.report();
        return false;
    }

    private static int blend(GLContextState c, int slot, boolean paddedAlpha) {
        final int colorOp = IssuedState.blendEquation(c, slot, false);
        final int alphaOp = IssuedState.blendEquation(c, slot, true);
        return PipelineState.blend(factor(c, slot, IssuedState.SRC_RGB, colorOp, paddedAlpha), factor(c, slot, IssuedState.DST_RGB, colorOp, paddedAlpha), GlToVk.blendOp(colorOp),
            factor(c, slot, IssuedState.SRC_ALPHA, alphaOp, paddedAlpha), factor(c, slot, IssuedState.DST_ALPHA, alphaOp, paddedAlpha), GlToVk.blendOp(alphaOp));
    }

    private static int factor(GLContextState c, int slot, int field, int equation, boolean paddedAlpha) {
        if (equation == GL14.GL_MIN || equation == GL14.GL_MAX) return VK10.VK_BLEND_FACTOR_ONE;
        final int factor = GlToVk.blendFactor(IssuedState.blendFactor(c, slot, field));
        if (!paddedAlpha) return factor;
        return switch (factor) {
            case VK10.VK_BLEND_FACTOR_DST_ALPHA -> VK10.VK_BLEND_FACTOR_ONE;
            case VK10.VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA, VK10.VK_BLEND_FACTOR_SRC_ALPHA_SATURATE -> VK10.VK_BLEND_FACTOR_ZERO;
            default -> factor;
        };
    }
}
