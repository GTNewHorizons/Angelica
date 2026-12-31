package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.glrig.Approximations;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValuesAccess;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.FakeImages;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.TestStages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.VK10;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.vulkan.gl.GlStates.SIZE;
import static com.gtnewhorizons.angelica.vulkan.gl.GlStates.on;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DrawStateTest {

    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int POINTS = VK10.VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
    private static final int LINES = VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
    private static final int TRIANGLES = VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    private static final int UINT = GL11.GL_UNSIGNED_INT;
    private static final int UNBLENDABLE = VK10.VK_FORMAT_R32G32B32A32_SFLOAT;

    private interface Field {
        Object of(PipelineState s, DynamicValues v);
    }

    private static final class Row {
        private final String name;
        private final Consumer<GLContextState> gl;
        private final Field field;
        private final Object expected;
        private DeviceFeature[] missing = {};
        private int[] colors = {RGBA8, RGBA8};
        private int topology = TRIANGLES;
        private int indexType;
        private Approximation approximation;

        Row(String name, Consumer<GLContextState> gl, Field field, Object expected) {
            this.name = name;
            this.gl = gl;
            this.field = field;
            this.expected = expected;
        }

        Row without(DeviceFeature... features) {
            missing = features;
            return this;
        }

        Row colors(int... formats) {
            colors = formats;
            return this;
        }

        Row topology(int vk) {
            topology = vk;
            return this;
        }

        Row indices(int type) {
            indexType = type;
            return this;
        }

        Row reports(Approximation result) {
            approximation = result;
            return this;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static Row row(String name, Consumer<GLContextState> gl, Field field, Object expected) {
        return new Row(name, gl, field, expected);
    }

    private static Field ints(String group) {
        return (_, v) -> DynamicValuesAccess.ints(v, group);
    }

    private static final Field BLENDS = (s, _) -> List.of(s.blend[0] != 0, s.blend[1] != 0);
    private static final Field LINE_MODE = (s, _) -> s.lineMode;
    private static final Field POINT_SIZE = (s, _) -> s.pointSize;
    private static final Field VIEWPORT = (_, v) -> DynamicValuesAccess.floats(v, "VIEWPORT");
    private static final Field SCISSOR = ints("SCISSOR");

    private static void blendOver(GLContextState c) {
        on(c.blendMode);
        c.blendState.setAll(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
    }

    private static void linesAndPoints(GLContextState c) {
        c.polygonState.setFrontMode(GL11.GL_LINE);
        c.polygonState.setBackMode(GL11.GL_POINT);
    }

    private static Consumer<GLContextState> viewport(float x, float y, float width, float height) {
        return c -> {
            final float[] rect = {x, y, width, height};
            for (int i = 0; i < 4; i++) {
                c.viewportFloats.setFloat(i, rect[i]);
            }
        };
    }

    private static Consumer<GLContextState> scissor(int x, int y, int width, int height) {
        return c -> {
            on(c.scissorTest);
            c.scissorState.setScissor(x, y, width, height);
        };
    }

    private static void smooth(GLContextState c) {
        on(c.lineSmoothState);
    }

    private static void restartInts(GLContextState c) {
        Reflect.set(c, "restartActiveMask", 1 << 2);
    }

    static Stream<Row> colorAndRaster() {
        final int bresenham = KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_BRESENHAM_KHR;
        return Stream.of(
            row("blending a format that cannot", DrawStateTest::blendOver, BLENDS, List.of(true, false)).colors(RGBA8, GL30.GL_RGBA32F).reports(Approximation.BLEND_FORMAT),
            row("blending integers", DrawStateTest::blendOver, BLENDS, List.of(true, false)).colors(RGBA8, GL30.GL_RGBA8UI),
            row("two polygon modes", DrawStateTest::linesAndPoints, (s, _) -> s.polygonMode, VK10.VK_POLYGON_MODE_LINE).reports(Approximation.TWO_POLYGON_MODES),
            row("smooth lines", DrawStateTest::smooth, LINE_MODE, KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_RECTANGULAR_SMOOTH_KHR).topology(LINES),
            row("smooth lines without the feature", DrawStateTest::smooth, LINE_MODE, bresenham).topology(LINES).without(DeviceFeature.SMOOTH_LINES).reports(Approximation.SMOOTH_LINES),
            row("lines wider than the device's", c -> c.lineState.setWidth(1000f), (_, v) -> DynamicValuesAccess.floats(v, "LINE_WIDTH"), List.of(64f)).topology(LINES).reports(Approximation.LINE_WIDTH),
            row("a unit of polygon offset is two steps", c -> {
                on(c.polygonOffsetFillState);
                c.polygonState.setOffsetUnits(1f);
                c.polygonState.setOffsetFactor(3f);
            }, (s, v) -> List.of(ints("DEPTH_BIAS_ENABLE").of(s, v), DynamicValuesAccess.floats(v, "DEPTH_BIAS")), List.of(List.of(1), List.of(2f, 0f, 3f))),
            row("points larger than the device's", c -> c.pointState.setSize(1e6f), POINT_SIZE, 2048f).topology(POINTS));
    }

    static Stream<Row> dynamicValues() {
        return Stream.of(
            row("a viewport larger than the device's", viewport(0, 0, 1e6f, 64), VIEWPORT, List.of(0f, 0f, 32768f, 64f, 0f, 1f)),
            row("a viewport outside the device's range", viewport(1e6f, 0, 64, 64), VIEWPORT, List.of(65471f, 0f, 64f, 64f, 0f, 1f)),
            row("an empty viewport", viewport(0, 0, 64, 0), (s, v) -> List.of(VIEWPORT.of(s, v), SCISSOR.of(s, v)), List.of(List.of(0f, 0f, 1f, 1f, 0f, 1f), List.of(0, 0, 0, 0))),
            row("a viewport without width", viewport(0, 0, 0, 64), SCISSOR, List.of(0, 0, 0, 0)),
            row("a scissor across the edges", scissor(-10, 40, 30, 100), SCISSOR, List.of(0, 40, 20, 24)),
            row("a scissor beside the targets", scissor(100, -50, 10, 10), SCISSOR, List.of(100, 0, 0, 0)),
            row("a scissor beyond the largest int", scissor(1, 1, Integer.MAX_VALUE, Integer.MAX_VALUE), SCISSOR, List.of(1, 1, 63, 63)),
            row("stencil values beyond eight bits", c -> {
                on(c.stencilTest);
                c.stencilState.setRefFront(300);
                c.stencilState.setRefBack(-1);
                c.stencilState.setValueMaskFront(0xFFF);
                c.stencilState.setValueMaskBack(1);
            }, (s, v) -> List.of(ints("STENCIL_REFERENCE").of(s, v), ints("STENCIL_COMPARE_MASK").of(s, v)), List.of(List.of(255, 0), List.of(255, 1))),
            row("restart in a list without the feature", DrawStateTest::restartInts, ints("PRIMITIVE_RESTART"), List.of(0)).indices(UINT).without(DeviceFeature.PRIMITIVE_TOPOLOGY_LIST_RESTART).reports(Approximation.LIST_RESTART));
    }

    private final FakeImages images = new FakeImages(format -> format == UNBLENDABLE ? ~VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT : -1);

    private Attachment attachment(int internalFormat) {
        final ImageVersion image = (ImageVersion) images.allocator.create("target", GL11.GL_TEXTURE_2D, images.formats.resolve(internalFormat), SIZE, SIZE, 1, 1);
        return new Attachment(image.image(), image, image.levelRange(0), 0, 1L, image.format().vkFormat());
    }

    private RenderTargets targets(int... formats) {
        final Attachment[] colors = new Attachment[formats.length];
        for (int i = 0; i < formats.length; i++) {
            colors[i] = attachment(formats[i]);
        }
        final Attachment depthStencil = attachment(GL30.GL_DEPTH24_STENCIL8);
        return new RenderTargets(colors, depthStencil, depthStencil, SIZE, SIZE, true);
    }

    @ParameterizedTest
    @MethodSource({"colorAndRaster", "dynamicValues"})
    void aStateReachesItsField(Row row) {
        final VkCaps caps = TestCaps.without(row.missing);
        final PipelineState state = new PipelineState();
        final PipelineInputs pipeline = new PipelineInputs(caps, state);
        final DynamicInputs dynamic = new DynamicInputs(caps);
        final DynamicValues values = new DynamicValues();
        final GLContextState c = GlStates.initial();
        final ProgramExecutable program = TestStages.withOutputs(0xFF);
        final RenderTargets targets = targets(row.colors);
        if (row.approximation != null) Approximations.forget(row.approximation);
        for (int i = 0; i < 2; i++) {
            if (i == 1) row.gl.accept(c);
            pipeline.update(GLContextState.GEN_ALL, c, program, targets, row.topology);
            dynamic.update(GLContextState.GEN_ALL, c, state, targets, row.topology, row.indexType, values);
            if (row.approximation != null) assertEquals(i == 1, Approximations.reported(row.approximation));
        }
        assertEquals(row.expected, row.field.of(state, values));
    }

    @Test
    void depthAndStencilWritesFollowTheStateThatAllowsThem() {
        final int depth = VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        final int stencil = VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        final GLContextState c = GlStates.initial();
        final RenderTargets t = targets(RGBA8);
        final List<Runnable> steps = List.of(() -> {}, () -> on(c.depthTest), () -> on(c.stencilTest), () -> c.stencilState.setZFailOpBack(GL11.GL_INVERT), () -> c.stencilState.setWriteMaskBack(0xFF00),
            () -> c.depthState.setEnabled(false), () -> c.stencilState.setWriteMaskBack(1), () -> on(c.rasterizerDiscard));
        final List<Integer> writes = new ArrayList<>();
        for (Runnable step : steps) {
            step.run();
            writes.add(DynamicInputs.depthStencilWrites(c, t));
        }
        assertEquals(List.of(0, depth, depth, depth | stencil, depth, 0, stencil, 0), writes);
    }

    private static void assertMapped(int first, int last, IntUnaryOperator map, int... gl) {
        assertArrayEquals(IntStream.rangeClosed(first, last).toArray(), IntStream.of(gl).map(map).toArray());
    }

    @Test
    void enumsHaveTheirVulkanValues() {
        assertMapped(VK10.VK_BLEND_FACTOR_ZERO, VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA, GlToVk::blendFactor, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR,
            GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_DST_ALPHA, GL14.GL_CONSTANT_COLOR,
            GL14.GL_ONE_MINUS_CONSTANT_COLOR, GL14.GL_CONSTANT_ALPHA, GL14.GL_ONE_MINUS_CONSTANT_ALPHA, GL11.GL_SRC_ALPHA_SATURATE, GL33.GL_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_COLOR,
            GL15.GL_SRC1_ALPHA, GL33.GL_ONE_MINUS_SRC1_ALPHA);
        assertMapped(VK10.VK_BLEND_OP_ADD, VK10.VK_BLEND_OP_MAX, GlToVk::blendOp, GL14.GL_FUNC_ADD, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MIN, GL14.GL_MAX);
        assertMapped(VK10.VK_STENCIL_OP_KEEP, VK10.VK_STENCIL_OP_DECREMENT_AND_WRAP, GlToVk::stencilOp, GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_INVERT, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP);
    }
}
