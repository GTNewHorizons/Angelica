package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineKey.Library;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.shader.TestStages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.VK10;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.blending;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.key;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class PipelineKeyTest {

    private static final ProgramStages PLAIN = TestStages.linked(null, 0L, 0L);
    private static final ProgramStages CLIPPING = TestStages.clipping(null, 1L, 2L, 8, 3L, 4L, 5L);
    private static final int ONE = VK10.VK_BLEND_FACTOR_ONE;
    private static final int SRC1 = VK10.VK_BLEND_FACTOR_SRC1_ALPHA;
    private static final int ADD = VK10.VK_BLEND_OP_ADD;
    private static final int SUBTRACT = VK10.VK_BLEND_OP_SUBTRACT;
    private static final int MIN = VK10.VK_BLEND_OP_MIN;
    private static final int BRESENHAM = KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_BRESENHAM_KHR;

    private static Arguments field(String name, Consumer<PipelineState> change, Library... owners) {
        return arguments(name, change, EnumSet.copyOf(List.of(owners)));
    }

    static Stream<Arguments> fields() {
        final Library input = Library.VERTEX_INPUT;
        final Library raster = Library.PRE_RASTERIZATION;
        final Library shader = Library.FRAGMENT_SHADER;
        final Library output = Library.FRAGMENT_OUTPUT;
        final Formats withoutDepth = Formats.of(IntStream.generate(() -> VK10.VK_FORMAT_R8G8B8A8_UNORM).limit(PipelineState.MAX_SLOTS).toArray(), 0, 0);
        return Stream.of(
            field("stages", s -> s.stages = TestStages.clipping(null, 1L, 2L, 8, 3L, 4L, 5L), raster, shader),
            field("vertex input", s -> s.vertexInput = VertexInputLayout.of(List.of(new Binding(0, false)), List.of(), 0), input),
            field("topology class", s -> s.topologyClass = Topology.CLASS_POINT, input),
            field("polygon mode", s -> s.polygonMode = VK10.VK_POLYGON_MODE_LINE, raster),
            field("line mode", s -> s.lineMode = BRESENHAM, raster),
            field("depth clamp", s -> s.depthClamp = true, raster),
            field("provoking vertex", s -> s.provokingLast = true, raster),
            field("clip range", s -> s.negativeOneToOne = true, raster),
            field("point size", s -> s.pointSize = 4.0f, raster),
            field("disabled clip planes", s -> s.disabledClipPlanes = 0x80, raster),
            field("formats", s -> s.formats = withoutDepth, output),
            field("no blending in slot 0", s -> s.blend[0] = 0, output),
            field("no blending in slot 7", s -> s.blend[7] = 0, output),
            field("source color in slot 0", s -> s.blend[0] = PipelineState.blend(ONE, SRC1, SUBTRACT, SRC1, SRC1, MIN), output),
            field("destination color", s -> s.blend[1] = PipelineState.blend(SRC1, ONE, SUBTRACT, SRC1, SRC1, MIN), output),
            field("source alpha", s -> s.blend[1] = PipelineState.blend(SRC1, SRC1, SUBTRACT, ONE, SRC1, MIN), output),
            field("destination alpha in slot 7", s -> s.blend[7] = PipelineState.blend(SRC1, SRC1, SUBTRACT, SRC1, ONE, MIN), output),
            field("color op", s -> s.blend[1] = PipelineState.blend(SRC1, SRC1, ADD, SRC1, SRC1, MIN), output),
            field("alpha op", s -> s.blend[1] = PipelineState.blend(SRC1, SRC1, SUBTRACT, SRC1, SRC1, ADD), output),
            field("write mask in slot 0", s -> s.writeMask[0] = VK10.VK_COLOR_COMPONENT_A_BIT, output),
            field("write mask in slot 7", s -> s.writeMask[7] = VK10.VK_COLOR_COMPONENT_A_BIT, output),
            field("logic op enable", s -> s.logicOpEnable = false, output),
            field("logic op", s -> s.logicOp = VK10.VK_LOGIC_OP_XOR, output));
    }

    private static Set<Library> differing(PipelineKey a, PipelineKey b) {
        final Set<Library> differing = EnumSet.noneOf(Library.class);
        for (Library library : Library.values()) {
            if (!a.library(library).equals(b.library(library))) differing.add(library);
        }
        return differing;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fields")
    void aFieldIsInTheKeyOfItsLibraries(String name, Consumer<PipelineState> change, Set<Library> owners) {
        final PipelineKey base = key(blending(CLIPPING));
        final PipelineKey changed = key(with(blending(CLIPPING), change));
        assertNotEquals(base, changed);
        assertEquals(owners, differing(base, changed));
    }

    private static Arguments row(String name, boolean counts, PipelineState base, Consumer<PipelineState> change) {
        return arguments(name, counts, base, change);
    }

    private static PipelineState with(PipelineState state, Consumer<PipelineState> change) {
        change.accept(state);
        return state;
    }

    static Stream<Arguments> conditions() {
        final List<Attribute> constant = List.of(new Attribute(1, 0, VK10.VK_FORMAT_R32G32B32A32_SFLOAT, 16, 16));
        return Stream.of(
            row("blending with zero, zero and add", true, state(PLAIN), s -> s.blend[0] = PipelineState.blend(0, 0, ADD, 0, 0, ADD)),
            row("a disabled logic op", false, state(PLAIN), s -> s.logicOp = VK10.VK_LOGIC_OP_XOR),
            row("the binding of the constants", true, with(state(PLAIN), s -> s.vertexInput = VertexInputLayout.of(List.of(new Binding(0, false)), constant, 1 << 1)),
                s -> s.vertexInput = VertexInputLayout.of(List.of(new Binding(15, false)), constant, 1 << 1)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("conditions")
    void someStateCountsOnlyWhereItIsUsed(String name, boolean counts, PipelineState base, Consumer<PipelineState> change) {
        final PipelineKey before = key(base);
        assertEquals(counts, !before.equals(key(with(base, change))));
    }

    @Test
    void onlyTheShaderLibrariesBelongToTheirProgramAndNoTwoShareAKey() {
        final Set<PipelineKey> keys = new HashSet<>(Set.of(key(state(PLAIN))));
        for (Library library : Library.values()) {
            final PipelineKey key = key(state(PLAIN)).library(library);
            assertEquals(library == Library.PRE_RASTERIZATION || library == Library.FRAGMENT_SHADER ? PLAIN.serial : 0L, key.stagesSerial(), library.name());
            keys.add(key);
        }
        assertEquals(1 + Library.values().length, keys.size(), Arrays.toString(Library.values()));
    }
}
