package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.SpirvTestShaders;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;

class BindingMergeTest {

    private static final int VERTEX_AND_FRAGMENT = VK10.VK_SHADER_STAGE_VERTEX_BIT | VK10.VK_SHADER_STAGE_FRAGMENT_BIT;
    private static final int MANY_DYNAMIC = 8;

    private static final ImageType SAMPLER_2D = new ImageType(Spv.SpvDim2D, false, false, false, Spvc.SPVC_BASETYPE_FP32, Spv.SpvImageFormatUnknown);
    private static final ImageType SAMPLER_3D = new ImageType(Spv.SpvDim3D, false, false, false, Spvc.SPVC_BASETYPE_FP32, Spv.SpvImageFormatUnknown);
    private static final ImageType R32F_2D = new ImageType(Spv.SpvDim2D, false, false, false, Spvc.SPVC_BASETYPE_FP32, Spv.SpvImageFormatR32f);
    private static final ImageType RGBA8_2D = new ImageType(Spv.SpvDim2D, false, false, false, Spvc.SPVC_BASETYPE_FP32, Spv.SpvImageFormatRgba8);

    private static final String VS = """
        #version 460 core
        layout(location = 0) in vec2 a_pos;
        uniform sampler2D zOnlyVertex;
        uniform sampler2D tex;
        layout(std140) uniform Shared { vec4 offset; };
        uniform vec4 u_vs;
        layout(location = 0) out vec2 uv;
        void main() { gl_Position = vec4(a_pos, 0.0, 1.0) + offset + u_vs + texture(tex, a_pos) + texture(zOnlyVertex, a_pos); uv = a_pos; }
        """;

    private static final String FS = """
        #version 460 core
        uniform sampler2D aOnlyFragment;
        uniform sampler2D tex;
        layout(std140) uniform Another { vec4 tint; };
        layout(std140) uniform Shared { vec4 offset; };
        uniform vec4 u_fs;
        layout(location = 0) in vec2 uv;
        layout(location = 0) out vec4 fragColor;
        void main() { fragColor = texture(tex, uv) + texture(aOnlyFragment, uv) + offset + tint + u_fs; }
        """;

    private static StageLayout assign(ByteBuffer spirv, ShaderType type) {
        return SpirvPatcher.remap(spirv, new VulkanBindingPolicy(), type.id);
    }

    private static ByteBuffer compile(String source, ShaderType type) {
        return SpirvTestShaders.compileOrFail(source, ShaderTransform.shaderKindFor(type.id));
    }

    static Map<String, List<Integer>> reflectBindings(ByteBuffer spirv) {
        final Map<String, List<Integer>> out = new HashMap<>();
        return SpirvReflector.withSpvc(spirv, null, (compiler, resources, stack) -> {
            for (int type : new int[] {Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER}) {
                SpirvReflector.forEachResource(resources, type, stack, (_, r) -> out.put(
                    Spvc.spvc_compiler_get_name(compiler, type == Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER ? r.base_type_id() : r.id()),
                    List.of(Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationDescriptorSet), Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationBinding))));
            }
            return out;
        });
    }

    @Test
    void sharedResourcesGetOneBindingAndDefaultBlocksOneEach() {
        final ByteBuffer vs = compile(VS, ShaderType.VERTEX);
        final ByteBuffer fs = compile(FS, ShaderType.FRAGMENT);
        try {
            final StageLayout vertex = assign(vs, ShaderType.VERTEX);
            final StageLayout fragment = assign(fs, ShaderType.FRAGMENT);
            final ProgramLayout layout = ProgramLayout.merge(List.of(vertex, fragment), MANY_DYNAMIC);
            assertEquals(List.of(VK10.VK_SHADER_STAGE_FRAGMENT_BIT, VERTEX_AND_FRAGMENT, VK10.VK_SHADER_STAGE_VERTEX_BIT), layout.resources().stream().map(Binding::stages).toList());
            assertEquals(VERTEX_AND_FRAGMENT, layout.uniformBlocks().get(3).stages());
            layout.patch(vs, vertex);
            layout.patch(fs, fragment);
            assertEquals(Map.of("tex", List.of(0, 1), "zOnlyVertex", List.of(0, 2), "gl_DefaultUniformBlock", List.of(1, 0), "Shared", List.of(1, 3)), reflectBindings(vs));
            assertEquals(Map.of("aOnlyFragment", List.of(0, 0), "tex", List.of(0, 1), "gl_DefaultUniformBlock", List.of(1, 1), "Another", List.of(1, 2), "Shared", List.of(1, 3)), reflectBindings(fs));
        } finally {
            memFree(vs);
            memFree(fs);
        }
    }

    private static StageLayout stage(ShaderType type, Resource... resources) {
        return new StageLayout(type, List.of(resources), List.of(), List.of(), Map.of(), List.of(), Set.of(), Set.of(), StageLayout.NO_CAPABILITY, 0, 0L);
    }

    private static Resource resource(Kind kind, String name, int count, int size, ImageType image, int explicitBinding) {
        return new Resource(1, kind, name, count > 1 ? 1 : 0, count, size, 0, image, explicitBinding, true, false, true);
    }

    private static Resource sampler(String name, ImageType image, int count, int explicitBinding) {
        return resource(Kind.SAMPLER, name, count, 0, image, explicitBinding);
    }

    private static Resource block(String name, int count, int size) {
        return resource(Kind.UNIFORM_BLOCK, name, count, size, null, StageLayout.NO_BINDING);
    }

    private static Resource defaultBlock() {
        return resource(Kind.DEFAULT_BLOCK, "gl_DefaultUniformBlock", 1, 16, null, StageLayout.NO_BINDING);
    }

    @Test
    void theOrderOfStagesDoesNotMatter() {
        final StageLayout vertex = stage(ShaderType.VERTEX, sampler("b", SAMPLER_2D, 1, 3), block("Z", 1, 16), defaultBlock());
        final StageLayout geometry = stage(ShaderType.GEOMETRY, sampler("a", SAMPLER_3D, 2, StageLayout.NO_BINDING), block("A", 1, 32));
        final StageLayout fragment = stage(ShaderType.FRAGMENT, block("Z", 1, 16), sampler("b", SAMPLER_2D, 1, StageLayout.NO_BINDING), defaultBlock());
        final ProgramLayout forward = ProgramLayout.merge(List.of(vertex, geometry, fragment), 3);
        final ProgramLayout backward = ProgramLayout.merge(List.of(fragment, geometry, vertex), 3);
        assertEquals(forward.resources(), backward.resources());
        assertEquals(forward.uniformBlocks(), backward.uniformBlocks());
        assertEquals(3, forward.resources().get(1).explicitBinding());
        final StageLayout other = stage(ShaderType.FRAGMENT, sampler("b", SAMPLER_3D, 1, StageLayout.NO_BINDING));
        assertEquals(rejection(vertex, other), rejection(other, vertex));
    }

    static Stream<Arguments> mismatches() {
        return Stream.of(
            Arguments.of("count", sampler("x", SAMPLER_2D, 2, StageLayout.NO_BINDING), sampler("x", SAMPLER_2D, 3, StageLayout.NO_BINDING), "array sizes 2 and 3"),
            Arguments.of("size", block("x", 1, 16), block("x", 1, 32), "block sizes 16 and 32"),
            Arguments.of("binding", sampler("x", SAMPLER_2D, 1, 4), sampler("x", SAMPLER_2D, 1, 5), "layout(binding = 4) and layout(binding = 5)"),
            Arguments.of("samplerAndImage", sampler("x", SAMPLER_2D, 1, StageLayout.NO_BINDING), resource(Kind.STORAGE_IMAGE, "x", 1, 0, R32F_2D, StageLayout.NO_BINDING), "sampler2D and image2D"),
            Arguments.of("imageFormat", resource(Kind.STORAGE_IMAGE, "x", 1, 0, RGBA8_2D, StageLayout.NO_BINDING), resource(Kind.STORAGE_IMAGE, "x", 1, 0, R32F_2D, StageLayout.NO_BINDING), "formats"));
    }

    private static String rejection(StageLayout... stages) {
        return assertThrows(LinkRejectedException.class, () -> ProgramLayout.merge(List.of(stages), MANY_DYNAMIC)).getMessage();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mismatches")
    void oneNameDeclaredTwoWaysFailsTheLink(String name, Resource vertex, Resource fragment, String expected) {
        final String log = rejection(stage(ShaderType.VERTEX, vertex), stage(ShaderType.FRAGMENT, fragment));
        assertTrue(log.contains("'x'") && log.contains("vertex and fragment") && log.contains(expected), log);
    }

    @Test
    void aSamplerMovedToATextureSlotInOneStageSharesItsUnitsWithTheOther() {
        final Resource moved = resource(Kind.TEXTURE, "angelica_moved_sampler_tex", 1, 0, SAMPLER_2D, StageLayout.NO_BINDING);
        final ProgramLayout layout = ProgramLayout.merge(List.of(stage(ShaderType.VERTEX, sampler("tex", SAMPLER_2D, 1, 7)), stage(ShaderType.FRAGMENT, moved)), MANY_DYNAMIC);
        final ProgramExecutable program = new ProgramExecutable();
        program.applyLayout(layout);
        assertEquals(List.of("tex", "tex"), program.resources.stream().map(r -> r.layout().glName()).toList());
        assertEquals(7, program.resources.get(1).units()[0]);
        assertSame(program.resources.get(0).units(), program.resources.get(1).units());
    }

    @Test
    void aSeparateTextureFailsTheLink() {
        assertTrue(rejection(stage(ShaderType.FRAGMENT, resource(Kind.TEXTURE, "t", 1, 0, SAMPLER_2D, StageLayout.NO_BINDING))).contains("'t'"));
    }

    @Test
    void namedBlocksPastTheDynamicBudgetBindStatically() {
        final ProgramLayout layout = ProgramLayout.merge(List.of(stage(ShaderType.FRAGMENT, block("C", 1, 16), block("B", 2, 16), block("A", 1, 16), defaultBlock())), 3);
        assertEquals(List.of("gl_DefaultUniformBlock", "A", "B", "C"), layout.uniformBlocks().stream().map(Binding::name).toList());
        assertEquals(List.of(true, true, false, true), layout.uniformBlocks().stream().map(Binding::dynamic).toList());
    }

    @Test
    void blockArraysAreOneGlBlockPerElement() {
        final Resource array = resource(Kind.UNIFORM_BLOCK, "B", 2, 16, null, 4);
        final ProgramExecutable program = new ProgramExecutable();
        program.applyLayout(ProgramLayout.merge(List.of(stage(ShaderType.VERTEX, array, block("A", 1, 32))), MANY_DYNAMIC));
        assertEquals(List.of("A", "B[0]", "B[1]"), program.uniformBlocks.stream().map(b -> b.name).toList());
        assertEquals(List.of(0, 4, 5), program.uniformBlocks.stream().map(ProgramExecutable.UniformBlock::bindingPoint).toList());
        assertEquals(List.of(0, 1), program.blockBindings.stream().map(ProgramExecutable.BlockBinding::firstBlock).toList());
    }

    static Stream<Arguments> overLimits() {
        return Stream.of(
            Arguments.of(sampler("x", SAMPLER_2D, 17, StageLayout.NO_BINDING), "too many texture samplers: 17, the limit is 16"),
            Arguments.of(resource(Kind.BUFFER_TEXTURE, "x", 1025, 0, SAMPLER_2D, StageLayout.NO_BINDING), "too many textures: 1025, the limit is 1024"),
            Arguments.of(resource(Kind.STORAGE_IMAGE, "x", 17, 0, R32F_2D, StageLayout.NO_BINDING), "too many images: 17, the limit is 16"),
            Arguments.of(resource(Kind.STORAGE_BUFFER, "x", 17, 16, null, StageLayout.NO_BINDING), "too many storage blocks: 17, the limit is 16"),
            Arguments.of(block("x", 16, 16), "uniform blocks, its loose uniforms counted as one: 16, the limit is 15"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("overLimits")
    void aStageOverADeviceLimitFailsTheLink(Resource tooMuch, String expected) {
        final ProgramLayout layout = ProgramLayout.merge(List.of(stage(ShaderType.VERTEX), stage(ShaderType.FRAGMENT, tooMuch)), MANY_DYNAMIC);
        final String log = overLimits(layout);
        assertTrue(log.contains("fragment shader") && log.contains(expected), log);
    }

    private static String overLimits(ProgramLayout layout) {
        return assertThrows(LinkRejectedException.class, () -> layout.rejectOverLimits(TestCaps.without().limits(), 16)).getMessage();
    }

    @Test
    void aUniformBlockPastTheBufferRangeFailsTheLink() {
        final ProgramLayout layout = ProgramLayout.merge(List.of(stage(ShaderType.FRAGMENT, block("x", 1, 65552))), MANY_DYNAMIC);
        assertEquals("Uniform block 'x' takes 65552 bytes, the device allows 65536", overLimits(layout));
    }

    @Test
    void fragmentOutputsShareALimitWithImagesAndStorageBlocks() {
        final ProgramLayout layout = ProgramLayout.merge(List.of(stage(ShaderType.FRAGMENT, resource(Kind.STORAGE_BUFFER, "b", 121, 16, null, StageLayout.NO_BINDING))), MANY_DYNAMIC);
        layout.rejectFragmentOutputsOver(7, TestCaps.without().limits());
        assertThrows(LinkRejectedException.class, () -> layout.rejectFragmentOutputsOver(8, TestCaps.without().limits()));
    }

    @Test
    void aBindingConflictIsFoundPastAStageWithoutOne() {
        final String log = rejection(stage(ShaderType.VERTEX, sampler("t", SAMPLER_2D, 1, StageLayout.NO_BINDING)), stage(ShaderType.GEOMETRY, sampler("t", SAMPLER_2D, 1, 3)), stage(ShaderType.FRAGMENT, sampler("t", SAMPLER_2D, 1, 5)));
        assertTrue(log.contains("geometry and fragment") && log.contains("layout(binding = 3) and layout(binding = 5)"), log);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "layout(std140) uniform B { vec4 a; vec4 b; }; | layout(std140) uniform B { vec4 b; vec4 a; }; | a + b",
        "struct S { vec4 a; vec4 b; }; layout(std140) uniform B { S s; }; | struct S { vec4 b; vec4 a; }; layout(std140) uniform B { S s; }; | s.a + s.b"})
    void blocksOfOneSizeWithOtherMembersFailTheLink(String vertex, String fragment, String sum) {
        final ByteBuffer vs = compile("#version 460 core\n" + vertex + "\nvoid main() { gl_Position = " + sum + "; }\n", ShaderType.VERTEX);
        final ByteBuffer fs = compile("#version 460 core\n" + fragment + "\nlayout(location = 0) out vec4 c;\nvoid main() { c = " + sum + "; }\n", ShaderType.FRAGMENT);
        try {
            assertTrue(rejection(assign(vs, ShaderType.VERTEX), assign(fs, ShaderType.FRAGMENT)).contains("different block members"));
        } finally {
            memFree(vs);
            memFree(fs);
        }
    }
}
