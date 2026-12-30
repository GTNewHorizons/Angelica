package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ColorMaskStack;
import com.gtnewhorizons.angelica.glsm.stacks.DepthStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LineStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PointStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ScissorStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.StencilStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ViewPortStateStack;
import com.gtnewhorizons.angelica.glsm.states.BooleanState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL45;

import java.util.List;
import java.util.Map;

final class GlStates {

    static final int SIZE = 64;

    private GlStates() {}

    static GLContextState initial() {
        final GLContextState c = Reflect.allocate(GLContextState.class);
        final int viewports = GLStateManager.MAX_VIEWPORTS;
        final Map<String, Object> states = Map.ofEntries(
            Map.entry("generations", new int[GLContextState.GEN_COUNT]),
            Map.entry("blendState", new BlendStateStack(1)),
            Map.entry("colorMask", new ColorMaskStack(2)),
            Map.entry("depthState", new DepthStateStack(3)),
            Map.entry("stencilState", new StencilStateStack(4)),
            Map.entry("polygonState", new PolygonStateStack(5)),
            Map.entry("lineState", new LineStateStack(6)),
            Map.entry("pointState", new PointStateStack(7)),
            Map.entry("viewportState", new ViewPortStateStack(8)),
            Map.entry("scissorState", new ScissorStateStack(9)),
            Map.entry("logicOpMode", new IntegerStateStack(GL11.GL_COPY, 10)),
            Map.entry("bufferBlendEnables", ArrayStateStack.indexed(11, PipelineState.MAX_SLOTS, 0)),
            Map.entry("bufferColorMasks", ArrayStateStack.indexed(12, PipelineState.MAX_SLOTS, 0)),
            Map.entry("bufferBlendFuncs", ArrayStateStack.indexed(13, PipelineState.MAX_SLOTS * 4, 0)),
            Map.entry("bufferBlendEquations", ArrayStateStack.indexed(14, PipelineState.MAX_SLOTS * 2, 0)),
            Map.entry("viewportRects", ArrayStateStack.indexed(15, viewports * 4, 0)),
            Map.entry("scissorRects", ArrayStateStack.indexed(16, viewports * 4, 0)),
            Map.entry("depthRanges", ArrayStateStack.indexed(17, viewports * 2, 0)),
            Map.entry("scissorEnables", ArrayStateStack.indexed(18, viewports, 0)),
            Map.entry("viewportFloats", ArrayStateStack.plain(19, 4, 0)),
            Map.entry("clipControl", ArrayStateStack.plain(20, 2, 0)));
        states.forEach((name, state) -> Reflect.set(c, name, state));
        for (String off : List.of("blendMode", "scissorTest", "rasterizerDiscard", "depthTest", "cullState", "stencilTest", "lineSmoothState",
            "colorLogicOpState", "polygonOffsetPointState", "polygonOffsetLineState", "polygonOffsetFillState", "depthClampState", "programPointSizeState")) {
            Reflect.set(c, off, new BooleanStateStack(GL11.GL_BLEND));
        }
        c.provokingVertex = GL32.GL_LAST_VERTEX_CONVENTION;
        c.clipControl.setInt(0, GL20.GL_LOWER_LEFT);
        c.clipControl.setInt(1, GL45.GL_NEGATIVE_ONE_TO_ONE);
        c.viewportFloats.setFloat(2, SIZE);
        c.viewportFloats.setFloat(3, SIZE);
        return c;
    }

    static void on(BooleanState state) {
        state.storeEnabled(true);
    }
}
