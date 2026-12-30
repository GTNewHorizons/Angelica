package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.BindingSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLink.Linked;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.RasterPrimitive;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.Traits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.vulkan.VK10;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.COMPUTE;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.FRAGMENT;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.GEOMETRY;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.TESSELATION_EVAL;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.VERTEX;
import static com.gtnewhorizons.angelica.vulkan.shader.LinkHarness.locations;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.lwjgl.system.MemoryUtil.memFree;

class VulkanLinkerTest {

    private static final String VS = """
        #version 330 core
        in vec3 a_pos;
        uniform float u_scale;
        out vec2 v_uv;
        void main() { gl_Position = vec4(a_pos * u_scale, 1.0); v_uv = a_pos.xy; }
        """;
    private static final String FS = """
        #version 330 core
        in vec2 v_uv;
        uniform sampler2D tex;
        uniform float u_scale;
        out vec4 color;
        void main() { color = texture(tex, v_uv) * u_scale; }
        """;
    private static final String GS = """
        #version 330 core
        layout(triangles) in;
        layout(line_strip, max_vertices = 3) out;
        in vec2 v_uv[];
        out vec2 g_uv;
        void main() {
            for (int i = 0; i < 3; i++) { gl_Position = gl_in[i].gl_Position; g_uv = v_uv[i]; EmitVertex(); }
            EndPrimitive();
        }
        """;
    private static final String CS = """
        #version 430 core
        layout(local_size_x = 8, local_size_y = 4) in;
        uniform sampler2D src;
        layout(r32ui) uniform uimage2D counter;
        layout(rgba8) uniform writeonly image2D dst;
        uniform vec4 u_tint;
        void main() {
            imageAtomicAdd(counter, ivec2(0), 1u);
            imageStore(dst, ivec2(gl_GlobalInvocationID.xy), texelFetch(src, ivec2(0), 0) * u_tint);
        }
        """;
    private static final String EXCHANGE = "#version 430 core\nlayout(local_size_x = 1) in;\nlayout(r32f) uniform image2D img;\nvoid main() { imageAtomicExchange(img, ivec2(0), 1.0); }\n";
    private static final long XOR_ON_ZERO = LogicOpKey.withClass(6L, 0, LogicOpKey.CLASS_RGBA8);
    private static final long XOR_ON_THREE = LogicOpKey.withClass(6L, 3, LogicOpKey.CLASS_RGBA8);

    private final LinkHarness harness = new LinkHarness(TestCaps.without());

    @AfterEach
    void close() {
        harness.close();
    }

    private static String fragment(String declarations, String value) {
        return "#version 430 core\n" + declarations + "\nout vec4 color;\nvoid main() { color = vec4(" + value + "); }\n";
    }

    private static String vertex(String declarations, String body) {
        return "#version 430 core\n" + declarations + "\nvoid main() { gl_Position = vec4(1.0); " + body + " }\n";
    }

    private static String geometry(String declarations, String value) {
        return "#version 430 core\nlayout(lines) in;\nlayout(points, max_vertices = 1) out;\n" + declarations + "\nvoid main() { gl_Position = vec4(" + value + "); EmitVertex(); }\n";
    }

    private static String at(int version, String source) {
        return source.replace("#version 430", "#version " + version);
    }

    private static Object[] withPlainVertex(Object... typesAndSources) {
        return concat(new Object[] {VERTEX, VS}, typesAndSources);
    }

    private static Object[] concat(Object[] first, Object... more) {
        return Stream.concat(Arrays.stream(first), Arrays.stream(more)).toArray();
    }

    private static Object[] pair(String vertexDeclarations, String fragmentDeclarations, String value) {
        return new Object[] {VERTEX, vertex(vertexDeclarations, ""), FRAGMENT, fragment(fragmentDeclarations, value)};
    }

    private static Arguments bad(String name, String log, Object... shaders) {
        return arguments(name, log, null, shaders);
    }

    private static Arguments lacking(DeviceFeature feature, String stage, Object... shaders) {
        return arguments(feature.name(), "The " + stage + " shader needs the device feature " + feature.vkName() + ", which this device does not have", feature, shaders);
    }

    static Stream<Arguments> programsThatDoNotLink() {
        final String oneSampler = "'tex' is declared differently in the vertex and fragment shaders: sampler3D and sampler2D";
        final String grid = " as an array of 2 dimensions";
        final String streams = "#version 430 core\nlayout(points) in;\nlayout(points, max_vertices = 1) out;\nlayout(stream = 1) out float s;\nvoid main() { s = 1.0; EmitStreamVertex(1); }\n";
        final String dual = "#version 430 core\nlayout(location = 0, index = 0) out vec4 color; layout(location = 1, index = 1) out vec4 factor;\nvoid main() { color = factor = vec4(1.0); }\n";
        return Stream.of(
            bad("no shaders", "No vertex shader"),
            bad("no vertex shader", "No vertex shader", FRAGMENT, FS),
            bad("compute with vertex", "compute shader cannot be linked together", withPlainVertex(COMPUTE, CS)),
            bad("tessellation", "The Vulkan backend has no tessellation, and a tessellation evaluation shader is attached", withPlainVertex(TESSELATION_EVAL,
                "#version 430 core\nlayout(triangles) in;\nvoid main() { gl_Position = gl_in[0].gl_Position; }\n")),
            bad("samplers of two types", oneSampler, VERTEX, VS.replace("uniform float u_scale;", "uniform float u_scale; uniform sampler3D tex;").replace("a_pos.xy;", "a_pos.xy + texture(tex, a_pos).xy;"), FRAGMENT, FS),
            bad("uniforms of two types", "Uniform 'u_scale' has different types", withPlainVertex(FRAGMENT, FS.replace("float u_scale", "vec4 u_scale"))),
            bad("a uniform and a sampler", "'tex' is a plain uniform in the vertex shader and a sampler", VERTEX, VS.replace("u_scale", "tex"), FRAGMENT, FS),
            bad("samplers in two dimensions", "'grid'" + grid, withPlainVertex(FRAGMENT, fragment("uniform sampler2D grid[2][3];", "texture(grid[1][2], vec2(0.0))"))),
            bad("images in two dimensions", "'grid'" + grid, withPlainVertex(FRAGMENT, fragment("layout(rgba8) uniform readonly image2D grid[2][3];", "imageLoad(grid[1][2], ivec2(0))"))),
            bad("blocks in two dimensions", "'Grid'" + grid, withPlainVertex(FRAGMENT, fragment("layout(std140) uniform Grid { vec4 a; } grid[2][3];", "grid[1][2].a"))),
            bad("a rectangle texture", "The fragment shader uses a rectangle texture or image", withPlainVertex(FRAGMENT, fragment("uniform sampler2DRect r;", "texture(r, vec2(0.0))"))),
            bad("a rectangle image", "The fragment shader uses a rectangle texture or image", withPlainVertex(FRAGMENT, fragment("layout(rgba8) uniform readonly image2DRect r;", "imageLoad(r, ivec2(0))"))),
            bad("a work group too large", "4096 invocations, the limit is 1024", COMPUTE, CS.replace("local_size_x = 8", "local_size_x = 1024")),
            bad("too many varyings", "The vertex shader's output 'many' needs 17 location(s), none of the 16 are left for it", VERTEX, vertex("out vec4 many[17];", "")),
            bad("a capability nobody knows", "The geometry shader needs SPIR-V capability " + Spv.SpvCapabilityGeometryStreams, withPlainVertex(GEOMETRY, streams)),
            bad("a second source beyond the first output", "Fragment output 'factor' takes 1 location(s) from 1, there are 1", withPlainVertex(FRAGMENT, dual)),
            bad("a multisample image", "The fragment shader uses a multisample image", withPlainVertex(FRAGMENT, fragment("layout(rgba8) uniform readonly image2DMS img;", "imageLoad(img, ivec2(0), 1)"))),
            bad("a multisample texture", "reads 'tex', a isampler2DMSArray, and the Vulkan backend has no multisample textures", withPlainVertex(FRAGMENT, fragment("uniform isampler2DMSArray tex;", "texelFetch(tex, ivec3(0), 0)"))),
            bad("another viewport", "The geometry shader writes gl_ViewportIndex, and the Vulkan backend has only one viewport", withPlainVertex(GEOMETRY, at(410, geometry("", "1.0")).replace("EmitVertex();", "gl_ViewportIndex = 1; EmitVertex();"))),
            bad("two locations of a uniform", "Uniform 'x' has layout(location = 3) and layout(location = 4)", pair("layout(location = 3) uniform float x;", "layout(location = 4) uniform float x;", "x")),
            bad("two uniforms on a location", "share location 4", pair("layout(location = 3) uniform float x[2];", "layout(location = 4) uniform float y;", "y")),
            bad("a uniform location too high", "Uniform 'x' takes 4 location(s) from 4094, there are 4096", pair("", "layout(location = 4094) uniform float x[4];", "x[3]")),
            bad("a longer input", "reads 'v' as float x 4", pair("out vec3 v;", "in vec4 v;", "v")),
            bad("an input of another base type", "reads 'v' as", pair("flat out ivec2 v;", "flat in uvec2 v;", "vec2(v), 0.0, 0.0")),
            bad("a longer input array", "reads 'v' as float in 3 locations", pair("out float v[2];", "in float v[3];", "v[2]")),
            bad("a longer input at a location", "reads 'v' as float x 4", pair("layout(location = 1) out vec2 v;", "layout(location = 1) in vec4 v;", "v")),
            bad("a block with other types", "with other members", pair("out B { vec2 a; vec4 b; } o;", "in B { vec4 a; vec2 b; } o;", "o.a.xy, o.b.xy")),
            bad("a block with other names", "with other members", pair("out B { vec2 a; vec2 b; } o;", "in B { vec2 b; vec2 a; } o;", "o.a.xy, o.b.xy")),
            bad("a structure with other types", "with other members", pair("struct S { vec2 a; vec4 b; }; out S o;", "struct S { vec4 a; vec2 b; }; in S o;", "o.a.xy, o.b.xy")),
            bad("a block with members elsewhere", "other members or locations", pair("out B { layout(location = 1) vec2 a; layout(location = 3) vec2 b; } o;",
                "in B { layout(location = 1) vec2 a; layout(location = 4) vec2 b; } o;", "o.a.xy, o.b.xy")),
            bad("a block with locations on one side", "other members or locations", pair("out B { layout(location = 1) vec2 a; layout(location = 2) vec2 b; } o;", "in B { vec2 a; vec2 b; } o;", "o.a.xy, o.b.xy")),
            bad("a block at another location", "input block 'A' is not an output of the previous stage", pair("layout(location = 1) out A { vec2 a; } x;", "layout(location = 3) in A { vec2 a; } y;", "y.a, 0.0, 0.0")));
    }

    static Stream<Arguments> inputsThatNobodyWrites() {
        final String variable = " shader input 'lost' has no matching output in the previous stage";
        final String block = "input block 'Lost' is not an output of the previous stage";
        return Stream.of(
            bad("a block at 330", block, withPlainVertex(FRAGMENT, at(330, fragment("in Lost { vec2 a; } lost;", "lost.a, 0.0, 0.0")))),
            bad("a block without an instance name", block, withPlainVertex(FRAGMENT, at(330, fragment("in Lost { vec2 a; };", "a, 0.0, 0.0")))),
            bad("a block with locations on its members", block, withPlainVertex(FRAGMENT, at(330, fragment("in Lost { layout(location = 2) vec2 a; } lost;", "lost.a, 0.0, 0.0")))),
            bad("a variable at 420", "fragment" + variable, withPlainVertex(FRAGMENT, at(420, fragment("in vec2 lost;", "lost, 0.0, 0.0")))),
            bad("a variable beside a stage at 420", "fragment" + variable, VERTEX, VS.replace("330", "420"), FRAGMENT, at(410, fragment("in vec2 lost;", "lost, 0.0, 0.0"))),
            bad("vertex to geometry", "geometry" + variable, withPlainVertex(GEOMETRY, geometry("in vec2 lost[];", "lost[1], 0.0, 0.0"))),
            bad("geometry to fragment", "fragment" + variable, withPlainVertex(GEOMETRY, GS, FRAGMENT, fragment("in vec2 lost;", "lost, 0.0, 0.0"))));
    }

    static Stream<Arguments> missingFeatures() {
        final String clips = VS.replace("v_uv = a_pos.xy;", "v_uv = a_pos.xy; gl_ClipDistance[0] = a_pos.x;");
        final String samples = FS.replace("330", "400").replace("* u_scale", "* float(gl_SampleID)");
        final String doubles = VS.replace("330", "400").replace("a_pos * u_scale", "vec3(dvec3(a_pos) * double(u_scale))");
        final String longs = VS.replace("330 core", "450 core\n#extension GL_ARB_gpu_shader_int64 : require").replace("a_pos * u_scale", "a_pos * float(int64_t(u_scale) * 3L)");
        final String loads = CS.replace("430 core", "430 core\n#extension GL_EXT_shader_image_load_formatted : require").replace("layout(rgba8) uniform writeonly", "uniform")
            .replace("texelFetch(src, ivec2(0), 0)", "(texelFetch(src, ivec2(0), 0) + imageLoad(dst, ivec2(0)))");
        return Stream.of(
            lacking(DeviceFeature.GEOMETRY_SHADER, "geometry", withPlainVertex(GEOMETRY, GS)),
            lacking(DeviceFeature.TESSELLATION_AND_GEOMETRY_POINT_SIZE, "geometry", withPlainVertex(GEOMETRY, GS.replace("EmitVertex();", "gl_PointSize = 7.0; EmitVertex();"))),
            lacking(DeviceFeature.GEOMETRY_SHADER, "fragment", withPlainVertex(FRAGMENT, fragment("", "float(gl_Layer)"))),
            lacking(DeviceFeature.SHADER_CLIP_DISTANCE, "vertex", VERTEX, clips),
            lacking(DeviceFeature.SAMPLE_RATE_SHADING, "fragment", withPlainVertex(FRAGMENT, samples)),
            lacking(DeviceFeature.SHADER_FLOAT64, "vertex", VERTEX, doubles),
            lacking(DeviceFeature.SHADER_INT64, "vertex", VERTEX, longs),
            lacking(DeviceFeature.SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT, "compute", COMPUTE, CS.replace("layout(rgba8) uniform", "uniform")),
            lacking(DeviceFeature.SHADER_STORAGE_IMAGE_READ_WITHOUT_FORMAT, "compute", COMPUTE, loads),
            lacking(DeviceFeature.UNIFORM_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING, "fragment", withPlainVertex(FRAGMENT, fragment("uniform samplerBuffer t[2]; uniform int i;", "texelFetch(t[i], 0)"))),
            lacking(DeviceFeature.STORAGE_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING, "fragment", withPlainVertex(FRAGMENT, fragment("layout(rgba8) uniform readonly imageBuffer t[2]; uniform int i;", "imageLoad(t[i], 0)"))),
            lacking(DeviceFeature.SHADER_IMAGE_FLOAT32_ATOMICS, "compute", COMPUTE, EXCHANGE),
            lacking(DeviceFeature.SHADER_IMAGE_FLOAT32_ATOMICS, "fragment", withPlainVertex(FRAGMENT, fragment("layout(r32f) uniform image2D img;", "imageAtomicExchange(img, ivec2(0), 1.0)"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"programsThatDoNotLink", "inputsThatNobodyWrites", "missingFeatures"})
    void aBadProgramFailsWithALogThatNamesTheReason(String name, String expected, DeviceFeature missing, Object[] shaders) {
        if (missing != null) harness.link(harness.program(shaders));
        try (LinkHarness h = new LinkHarness(missing == null ? TestCaps.without() : TestCaps.without(missing))) {
            final String log = h.rejection(h.program(shaders));
            assertTrue(log.contains(expected), log);
        }
    }

    @Test
    void whatIsLikeAMissingFeatureLinksWithoutIt() {
        try (LinkHarness h = new LinkHarness(TestCaps.without(DeviceFeature.SHADER_IMAGE_FLOAT32_ATOMICS, DeviceFeature.GEOMETRY_SHADER))) {
            h.link(h.program(COMPUTE, EXCHANGE.replace("imageAtomicExchange(img, ivec2(0), 1.0)", "imageStore(img, ivec2(0), vec4(1.0))")));
            h.link(h.program(COMPUTE, EXCHANGE.replace("r32f", "r32ui").replace("image2D", "uimage2D").replace("1.0)", "1u)")));
            final Linked linked = h.link(h.program(withPlainVertex(FRAGMENT, fragment("", "float(gl_PrimitiveID)"))));
            final ByteBuffer variant = linked.variants().fragmentSpirv(XOR_ON_ZERO).spirv();
            for (ByteBuffer spirv : List.of(h.executable.fragment.spirv, variant)) {
                assertEquals(Set.of(), SpirvPatcher.remap(spirv, new VulkanBindingPolicy(), FRAGMENT.id).features());
            }
            memFree(variant);
        }
    }

    @Test
    void anUncompiledShaderFailsTheLink() {
        final int program = harness.program(VERTEX, VS);
        final int broken = harness.shader(FRAGMENT, FS.replace("v_uv)", "undeclared)"));
        harness.objects.attach(program, broken);
        assertEquals("The fragment shader " + broken + " is not compiled", harness.rejection(program));
    }

    @ParameterizedTest
    @CsvSource({"sampler1DShadow, vec3(0.0), 2D", "sampler1DArrayShadow, vec3(0.0), 2D", "sampler1D, 0.0,", "sampler2DShadow, vec3(0.0),"})
    void onlyASamplerThatIsReadNeedsItsTextures(String sampler, String at, String instead) {
        harness.sampled = type -> !type.depth() || type.dimension() != Spv.SpvDim1D;
        final String declared = "uniform " + sampler + " shade;";
        harness.link(harness.program(pair("", declared, "1.0")));
        final int reading = harness.program(pair("", declared, "texture(shade, " + at + ")"));
        if (instead == null) harness.link(reading);
        else assertEquals("The fragment shader reads 'shade', a " + sampler + ", and this device has no such textures; use a " + sampler.replace("1D", instead), harness.rejection(reading));
    }

    private static Arguments unwritten(String name, ShaderType consumer, String source) {
        return arguments(name, Map.of("v_uv", 0), consumer, withPlainVertex(consumer, source));
    }

    private static Arguments dropped(String name, ShaderType consumer, String source) {
        return arguments(name, Map.of(), consumer, withPlainVertex(consumer, source));
    }

    private static Arguments matched(String name, Map<String, Integer> expected, String output, String input) {
        return arguments(name, expected, FRAGMENT, pair(output, input, expected.keySet().iterator().next() + ".xy, 0.0, 0.0"));
    }

    static Stream<Arguments> inputs() {
        final String builtins = "in vec4 angelica_FrontColor, angelica_TexCoord0; in float angelica_FogFragCoord;";
        return Stream.of(
            unwritten("never read", FRAGMENT, fragment("in vec2 v_uv; in vec3 lost;", "v_uv, 0.0, 0.0")),
            unwritten("one of two in a declaration", FRAGMENT, at(410, fragment("in vec2 lost, v_uv;", "v_uv, lost"))),
            unwritten("at a location", FRAGMENT, at(410, fragment("in vec2 v_uv; layout(location = 3) in vec2 lost;", "v_uv, lost"))),
            unwritten("integers", FRAGMENT, at(410, fragment("in vec2 v_uv; flat in ivec2 lost;", "v_uv, vec2(lost)"))),
            unwritten("an array of arrays", FRAGMENT, at(410, fragment("const int N = 1 + 1; in vec2 v_uv; in float lost[N][3];", "v_uv, lost[1][2], 0.0"))),
            unwritten("a matrix", FRAGMENT, at(410, fragment("in vec2 v_uv; in mat2 lost;", "lost * v_uv, 0.0, 0.0"))),
            unwritten("a structure", FRAGMENT, at(410, fragment("struct S { vec2 a; float b[2]; }; in vec2 v_uv; in S lost;", "v_uv, lost.a.x, lost.b[1]"))),
            unwritten("a block without an instance", FRAGMENT, fragment("in vec2 v_uv; in Lost { vec2 a; flat int b; }; float unused() { return a.x + float(b); }", "v_uv, 0.0, 0.0")),
            unwritten("a block with an instance", GEOMETRY, geometry("in vec2 v_uv[]; in Lost { vec2 a; float b[2]; } lost[]; float unused() { return lost[1].a.x + lost[0].b[1]; }", "v_uv[1], 0.0, 0.0")),
            unwritten("an array for each vertex", GEOMETRY, at(410, geometry("in vec2 v_uv[], lost[];", "v_uv[1], lost[1]"))),
            unwritten("an array sized by its type", GEOMETRY, at(410, geometry("in vec2 v_uv[]; in vec2[] lost;", "v_uv[1], lost[1]"))),
            unwritten("interpolated", FRAGMENT, at(410, fragment("in vec2 v_uv; in vec2 lost;", "interpolateAtCentroid(v_uv), interpolateAtCentroid(lost)"))),
            unwritten("an interpolated element", FRAGMENT, at(410, fragment("in vec2 v_uv; in vec2 lost[2];", "v_uv, interpolateAtSample(lost[1], 0)"))),
            unwritten("an interpolated member", FRAGMENT, at(410, fragment("in vec2 v_uv; in Lost { vec2 a; } lost; vec2 unused() { return interpolateAtOffset(lost.a, vec2(0.1)); }", "v_uv, vec2(0.0)"))),
            unwritten("an interpolated member without an instance", FRAGMENT, at(410, fragment("in vec2 v_uv; in Lost { vec2 a; }; vec2 unused() { return interpolateAtCentroid(a); }", "v_uv, vec2(0.0)"))),
            dropped("read at 410", FRAGMENT, at(410, fragment("in vec2 lost;", "lost, 0.0, 0.0"))),
            dropped("unread variable", FRAGMENT, fragment("in vec2 lost;", "0.0")),
            dropped("unread block", FRAGMENT, fragment("in Lost { vec2 a; } lost;", "0.0")),
            dropped("unread block with locations on its members", FRAGMENT, fragment("in Lost { layout(location = 2) vec2 a; } lost;", "0.0")),
            dropped("built-in varyings", FRAGMENT, at(460, fragment(builtins, "angelica_FrontColor + angelica_TexCoord0 * angelica_FogFragCoord"))),
            matched("other names", Map.of("z", 2), "layout(location = 2) out vec2 a;", "layout(location = 2) in vec2 z;"),
            matched("swapped names", Map.of("a", 1, "b", 0), "layout(location = 0) out vec2 a; layout(location = 1) out vec2 b;", "layout(location = 1) in vec2 a; layout(location = 0) in vec2 b;"),
            matched("an element of an array", Map.of("z", 2), "layout(location = 1) out vec2 a[3];", "layout(location = 2) in vec2 z;"),
            matched("components", Map.of("a", 0, "z", 0), "layout(location = 0) out vec2 a; layout(location = 0, component = 2) out vec2 b;", "layout(location = 0) in vec2 a; layout(location = 0, component = 2) in vec2 z;"),
            matched("a component found by its name", Map.of("z", 3), "layout(location = 3) out vec2 a; layout(location = 3, component = 2) out vec2 z;", "in vec2 z;"),
            matched("a location of the input alone", Map.of("z", 1), "out vec2 a; out vec2 z;", "layout(location = 5) in vec2 z;"),
            matched("a shorter input", Map.of("z", 0), "out vec4 z;", "in vec2 z;"),
            arguments("a block with another name", Map.of("B", 1), FRAGMENT, pair("layout(location = 1) out A { vec2 a; } x;", "layout(location = 1) in B { vec2 a; } y;", "y.a, 0.0, 0.0")),
            arguments("a block with another name and located members", Map.of("B", -1), FRAGMENT, pair("out A { layout(location = 1) vec2 a; };", "in B { layout(location = 1) vec2 a; };", "a, 0.0, 0.0")));
    }

    private Map<String, Integer> inputs(ShaderType stage) {
        final Map<String, Integer> located = locations(harness.reflect(stage).inputs());
        final Set<String> declared = SpirvPatcher.remap(harness.executable.stages[stage.ordinal()].spirv, new VulkanBindingPolicy(), stage.id).inputs().stream().map(StageLayout.Varying::name).collect(Collectors.toSet());
        assertTrue(declared.containsAll(located.keySet().stream().filter(name -> !name.contains(".")).toList()), declared + " of " + located);
        return declared.stream().collect(Collectors.toMap(name -> name, name -> located.getOrDefault(name, -1)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputs")
    void aStageKeepsTheInputsThatTheOneBeforeWritesWhereItWritesThem(String name, Map<String, Integer> expected, ShaderType consumer, Object[] shaders) {
        harness.link(harness.program(shaders));
        assertEquals(expected, inputs(consumer));
    }

    private static String placed(String located, String free, String a, String b, boolean input) {
        final String direction = input ? "in " : "out ";
        final String first = "layout(location = 3) " + direction + located.replace("@", a) + "; ";
        final String second = direction + free.replace("@", b) + "; ";
        return input ? second + first : first + second;
    }

    @ParameterizedTest(name = "{0} and {2}")
    @CsvSource({"mat3 @, @[2].y, vec4 @[4], @[3].y, 6", "vec2 @[3], @[2].y, 'mat2 @[2]', @[1][1].y, 6", "S @, @.f[1], vec4 @[4], @[3].y, 8", "vec4 @, @.y, S @, @.f[1], 4", "mat2 @[2], @[1][1].y, mat3 @, @[2].y, 0"})
    void aVaryingWithoutALocationIsPlacedBesideALocatedOne(String located, String readLocated, String free, String readFree, int at) {
        final String struct = "struct S { vec3 v; mat2 m; float f[2]; }; ";
        final String value = readLocated + " + " + readFree.replace("@", "#");
        final String vs = vertex(struct + placed(located, free, "a", "b", false), "");
        harness.link(harness.program(VERTEX, vs, FRAGMENT, fragment(struct + placed(located, free, "a", "b", true), value.replace("@", "a").replace("#", "b"))));
        assertPlaced(VERTEX, FRAGMENT, Map.of("a", 3, "b", at));
        harness.link(harness.program(VERTEX, vs, GEOMETRY, geometry(struct + placed(located, free, "a[]", "b[]", true) + placed(located, free, "c", "d", false), value.replace("@", "a[1]").replace("#", "b[0]")),
            FRAGMENT, fragment(struct + placed(located, free, "c", "d", true), value.replace("@", "c").replace("#", "d"))));
        assertPlaced(VERTEX, GEOMETRY, Map.of("a", 3, "b", at));
        assertPlaced(GEOMETRY, FRAGMENT, Map.of("c", 3, "d", at));
    }

    private void assertPlaced(ShaderType producer, ShaderType consumer, Map<String, Integer> expected) {
        assertEquals(expected, locations(harness.reflect(producer).outputs().stream().filter(v -> v.binaryOffset() != StageVariable.NO_BINARY_OFFSET).toList()));
        assertEquals(expected, locations(harness.reflect(consumer).inputs()));
    }

    @Test
    void aBlockWithLocationsOnItsMembersHasNoneItselfAndKeepsThem() {
        final String block = " Data { layout(location = 2) vec4 a; layout(location = 4) vec2 b; } data";
        final String vs = vertex("out" + block + "; out vec4 x, y, z;", "data.a = vec4(1.0); data.b = vec2(1.0); x = y = z = vec4(1.0);");
        harness.link(harness.program(VERTEX, vs, FRAGMENT, fragment("in" + block + "; in vec4 x, y, z;", "data.a + data.b.xyxy + x + y + z")));
        assertNoForbiddenLocations(VERTEX, FRAGMENT);
        assertEquals(Map.of("x", 0, "y", 1, "z", 3), locations(harness.reflect(FRAGMENT).inputs()));
        harness.link(harness.program(VERTEX, vs, GEOMETRY, geometry("in" + block + "[]; in vec4 z[];", "data[1].a + data[0].b.xyxy + z[1]")));
        assertNoForbiddenLocations(VERTEX, GEOMETRY);
        assertEquals(Map.of("z", 3), locations(harness.reflect(GEOMETRY).inputs()));
    }

    private void assertNoForbiddenLocations(ShaderType... stages) {
        for (ShaderType stage : stages) {
            final IntBuffer words = harness.executable.stages[stage.ordinal()].spirv.asIntBuffer();
            final Set<Integer> located = new HashSet<>();
            final Map<Integer, Integer> pointees = new HashMap<>();
            for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
                switch (SpirvWords.opcode(words, i)) {
                    case Spv.SpvOpDecorate -> { if (words.get(i + 2) == Spv.SpvDecorationLocation) located.add(words.get(i + 1)); }
                    case Spv.SpvOpMemberDecorate -> { if (words.get(i + 3) == Spv.SpvDecorationLocation) located.add(words.get(i + 1)); }
                    case Spv.SpvOpTypeArray -> pointees.put(words.get(i + 1), words.get(i + 2));
                    case Spv.SpvOpTypePointer -> pointees.put(words.get(i + 1), words.get(i + 3));
                    case Spv.SpvOpVariable -> {
                        int type = words.get(i + 1);
                        while (pointees.containsKey(type)) {
                            type = pointees.get(type);
                        }
                        final boolean opaque = words.get(i + 3) == Spv.SpvStorageClassUniformConstant;
                        assertFalse((opaque || located.contains(type)) && located.contains(words.get(i + 2)), stage + " %" + words.get(i + 2));
                    }
                    default -> {}
                }
            }
        }
    }

    private static Arguments attributes(String name, Object expected, Map<String, Integer> bound, String declarations, String position) {
        return arguments(name, expected, bound, VERTEX, new Object[] {VERTEX, vertex(declarations, "gl_Position = " + position + ";")}, 0);
    }

    private static Arguments outputs(String name, Object expected, int mask, Map<String, Integer> bound, String declarations, String body) {
        return arguments(name, expected, bound, FRAGMENT, withPlainVertex(FRAGMENT, "#version 430 core\n" + declarations + "\nvoid main() { " + body + " }\n"), mask);
    }

    static Stream<Arguments> bindings() {
        final String many = IntStream.range(0, 4).mapToObj(i -> "in mat4 m" + i + ";").collect(Collectors.joining());
        return Stream.of(
            attributes("a name that the shader lacks", Map.of("pos", 0), Map.of("other", 0), "layout(location = 0) in vec4 pos;", "pos"),
            attributes("a wide one behind a located one, whose binding does not count", Map.of("a", 3, "b", 6), Map.of("a", 0), "layout(location = 3) in mat3 a; in mat4 b;", "b * vec4(a[2], 1.0)"),
            attributes("bound out of order", Map.of("pos", 2, "mat", 4, "whole", 9), Map.of("mat", 4, "whole", 9, "pos", 2), "in vec3 pos; in mat2 mat; in ivec2 whole;", "vec4(mat * pos.xy, whole)"),
            attributes("two on one location", "share location 5", Map.of("mat", 4, "pos", 5), "in vec3 pos; in mat2 mat;", "vec4(mat * pos.xy, 0.0, 0.0)"),
            attributes("a run of locations", Map.of("pos", 0, "model", 3, "tint", 2), Map.of("tint", 2), "in vec3 pos; in mat4 model; in vec4 tint;", "model * vec4(pos, 1.0) + tint"),
            attributes("an unused one gives way", Map.of("pos", 4, "unused", 0), Map.of("unused", 4, "pos", 4), "in vec3 unused; in vec3 pos;", "vec4(pos, 1.0)"),
            attributes("an unused one without room", Map.of("m0", 0, "m1", 4, "m2", 8, "m3", 12), Map.of(), "in vec3 unused;" + many, "(m0 * m1 * m2 * m3)[0]"),
            outputs("two sources", Map.of("color", 0, "factor", 0), 1, Map.of(), "layout(location = 0, index = 0) out vec4 color; layout(location = 0, index = 1) out vec4 factor;", "color = factor = vec4(1.0);"),
            outputs("an array before smaller ones", Map.of("a", 4, "b", 5, "rest", 0), 0b111111, Map.of(), "layout(location = 4) out vec4 a; out vec4 b; out vec4 rest[4];", "a = b = rest[3] = vec4(1.0);"),
            outputs("an array behind a located one, whose binding does not count", Map.of("a", 3, "b", 4), 0xF8, Map.of("a", 1), "layout(location = 3) out vec4 a; out vec4 b[4];", "a = b[3] = vec4(1.0);"),
            outputs("all eight", Map.of("a", 0, "rest", 1), 0xFF, Map.of(), "layout(location = 0) out vec4 a; out vec4 rest[7];", "a = rest[0] = rest[6] = vec4(1.0);"),
            outputs("an array by its first element", Map.of("colors", 2), 0b1100, Map.of("colors[0]", 2), "out vec4 colors[2];", "colors[0] = colors[1] = vec4(1.0);"),
            outputs("one that pushes another aside", Map.of("color", 3, "second", 0), 0b1001, Map.of("second", 0, "color", 3), "out vec4 color; out vec4 second;", "color = second = vec4(1.0);"),
            outputs("beyond the color attachments", "Fragment output 'color' takes 1 location(s) from 8, there are 8", 0, Map.of("color", 8), "out vec4 color;", "color = vec4(1.0);"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bindings")
    void attributesAndOutputsAreWhereTheyAreBound(String name, Object expected, Map<String, Integer> bound, ShaderType stage, Object[] shaders, int mask) {
        final int id = harness.program(shaders);
        (stage == VERTEX ? harness.objects.program(id).attribLocationBindings : harness.objects.program(id).fragDataBindings).putAll(bound);
        if (expected instanceof String log) {
            assertTrue(harness.rejection(id).contains(log));
            return;
        }
        assertEquals(mask, harness.link(id).traits().fragmentOutputMask());
        final StageReflection reflection = harness.reflect(stage);
        assertEquals(expected, locations(stage == VERTEX ? reflection.inputs() : reflection.outputs()));
    }

    @Test
    void theTraitsAreThoseOfTheGeometryShader() {
        final Traits traits = harness.link(harness.program(withPlainVertex(GEOMETRY, GS, FRAGMENT, fragment("in vec2 g_uv;", "g_uv, 0.0, 0.0")))).traits();
        assertEquals(List.of(RasterPrimitive.LINES, GEOMETRY), List.of(traits.rasterPrimitive(), traits.lastPreRaster()));
    }

    private StageReflection reflect(ByteBuffer variant, ShaderType stage) {
        return SpirvReflector.reflectStage(variant, stage, VulkanBindingPolicy.DEFAULT_BLOCK_BINDING);
    }

    private void assertReplaces(ShaderType stage, ByteBuffer variant, Map<String, List<Integer>> bindings) {
        final StageReflection linked = harness.reflect(stage);
        assertEquals(locations(linked.inputs()), locations(reflect(variant, stage).inputs()));
        assertEquals(locations(linked.outputs()), locations(reflect(variant, stage).outputs()));
        final Map<String, List<Integer>> expected = new HashMap<>(BindingMergeTest.reflectBindings(harness.executable.stages[stage.ordinal()].spirv));
        expected.putAll(bindings);
        assertEquals(expected, BindingMergeTest.reflectBindings(variant));
    }

    @ParameterizedTest
    @EnumSource(value = ShaderType.class, names = {"VERTEX", "GEOMETRY"})
    void thePointSizeVariantFitsWhereTheLinkedStageWas(ShaderType last) {
        final String vs = VS.replace("v_uv = a_pos.xy;", "v_uv = a_pos.xy + texture(aVertex, a_pos.xy).xy;").replace("uniform float", "uniform sampler2D aVertex; uniform float");
        final String gs = GS.replace("in vec2 v_uv[];", "layout(location = 6) in vec2 v_uv[]; uniform sampler2D zGeometry; uniform vec2 u_shift;").replace("v_uv[i]; E", "v_uv[i] + u_shift + texture(zGeometry, v_uv[i]).xy; E");
        final int id = last == VERTEX ? harness.program(VERTEX, vs) : harness.program(VERTEX, vs, GEOMETRY, gs);
        harness.objects.program(id).attribLocationBindings.put("a_pos", 11);
        final ByteBuffer variant = harness.link(id).variants().lastSpirv(true, 0);
        try {
            assertReplaces(last, variant, Map.of());
            assertTrue(SpirvPatcher.remap(variant, new VulkanBindingPolicy(), last.id).has(StageLayout.WRITES_POINT_SIZE));
        } finally {
            memFree(variant);
        }
    }

    @Test
    void aFragmentVariantFitsBesideThePlainStage() {
        final int id = harness.program(withPlainVertex(FRAGMENT, FS.replace("out vec4 color;", "out vec4 color; out vec4 second;").replace("color =", "second = vec4(1.0); color =")));
        harness.objects.program(id).fragDataBindings.put("color", 3);
        final StageVariants.Fragment variant = harness.link(id).variants().fragmentSpirv(XOR_ON_THREE);
        try {
            assertReplaces(FRAGMENT, variant.spirv(), Map.of("angelica_LogicOpDst3", List.of(VulkanBindingPolicy.SET_LOGIC_OP_TARGETS, 3)));
            assertEquals(List.of(new BindingSpec(3, VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, 1, VK10.VK_SHADER_STAGE_FRAGMENT_BIT)), variant.set().bindings());
            assertEquals(1 << 3, variant.slots());
        } finally {
            memFree(variant.spirv());
        }
    }

    @Test
    void atomicCountersOfTwoStagesAreOneBinding() {
        final String vs = vertex("layout(binding = 2, offset = 4) uniform atomic_uint c;", "atomicCounterIncrement(c);");
        final String fs = fragment("layout(binding = 2, offset = 12) uniform atomic_uint d; layout(std430, binding = 2) buffer Storage { vec4 s; };", "float(atomicCounterIncrement(d)) + s.x");
        harness.link(harness.program(VERTEX, vs, FRAGMENT, fs));
        final var counters = harness.executable.resources.stream().filter(r -> r.layout().kind() == StageLayout.Kind.ATOMIC_COUNTER).toList();
        assertEquals(List.of(1, 2), List.of(counters.size(), harness.executable.resources.size()));
        assertEquals(16, counters.get(0).layout().size());
        assertArrayEquals(new int[] {2}, counters.get(0).units());
        assertEquals(-1, harness.executable.nameToLocation.getInt("c"));
    }

    @Test
    void uniformLocationsAndBindingsInTheSourceAreKept() {
        final String vs = vertex("const int BASE = 4; layout(location = BASE + 1) uniform float x; uniform vec4 other; layout(location = 0) uniform float a[3];", "gl_Position = other * x * a[2];");
        final String fs = fragment("layout(location = 9, binding = 5) uniform sampler2D tex[2]; layout(location = 5) uniform float x; uniform vec4 last;", "texture(tex[1], vec2(0.0)) * x + last");
        harness.link(harness.program(VERTEX, vs, FRAGMENT, fs));
        assertNoForbiddenLocations(FRAGMENT);
        final var locations = harness.executable.nameToLocation;
        assertEquals(List.of(0, 5, 9), List.of(locations.getInt("a"), locations.getInt("x"), locations.getInt("tex")));
        assertTrue(locations.getInt("other") > 10 && locations.getInt("last") > 10);
        assertArrayEquals(new int[] {5, 6}, harness.executable.unitsAt(9));
        assertEquals(1, harness.executable.arrayIndexBySlot[10]);
        assertNull(harness.executable.locationName[7]);
    }

    @Test
    void eachMemberOfAStructureAndEachRowOfAnArrayIsAUniform() {
        final String fs = fragment("struct Inner { vec2 a; float w[2]; }; struct Light { vec4 color; Inner inner; }; layout(location = 7) uniform Light light; uniform Light lights[2]; uniform Inner grid[2][3];"
            + "layout(location = 20) uniform float w[2][3]; struct S { mat2 m[2][2]; }; uniform S s;",
            "light.color + lights[1].color * lights[1].inner.w[1] + grid[1][2].a.x + w[1][2] * s.m[1][0][1].xyxy");
        harness.link(harness.program(withPlainVertex(FRAGMENT, fs)));
        final var locations = harness.executable.nameToLocation;
        assertEquals(List.of(7, 8, 9, -1, 20, 23), Stream.of("light.color", "light.inner.a", "light.inner.w", "light", "w[0]", "w[1]").map(locations::getInt).toList());
        final UniformMemberInfo[] info = harness.executable.fragment.infoBySlot;
        final Map<String, String> before = Map.of("lights[1].color", "lights[0].color", "lights[0].inner.w", "light.inner.w", "grid[0][1].a", "grid[0][0].a", "grid[1][0].a", "grid[0][0].a", "w[1]", "w[0]", "s.m[1]", "s.m[0]");
        final Map<String, Integer> distances = new HashMap<>();
        before.forEach((name, other) -> distances.put(name, info[locations.getInt(name)].offset() - info[locations.getInt(other)].offset()));
        assertEquals(Map.of("lights[1].color", 64, "lights[0].inner.w", 64, "grid[0][1].a", 48, "grid[1][0].a", 3 * 48, "w[1]", 48, "s.m[1]", 64), distances);
        final List<List<Integer>> arrays = Stream.of("light.inner.w", "w[1]", "s.m[1]").map(name -> info[locations.getInt(name)]).map(i -> List.of(i.arrayLen(), i.arrayStride())).toList();
        assertEquals(List.of(List.of(2, 16), List.of(3, 16), List.of(2, 32)), arrays);
    }

    private static ProgramStages stages(Linked linked) {
        final long[] modules = new long[ShaderType.values().length];
        if (linked.traits().fragmentOutputMask() != 0) modules[FRAGMENT.ordinal()] = 1L;
        return new ProgramStages(null, linked.traits(), linked.variants(), modules, 0L);
    }

    @Test
    void theContentHashCoversTheLayoutTheTraitsAndTheStages() {
        final Linked linked = harness.link(harness.program(withPlainVertex(FRAGMENT, FS)));
        final StageProgram[] all = harness.executable.stages;
        final StageProgram[] vertexOnly = all.clone();
        vertexOnly[FRAGMENT.ordinal()] = all[GEOMETRY.ordinal()];
        final Supplier<LayoutSpec> spec = () -> linked.layout().spec();
        final Traits otherTraits = harness.link(harness.program(VERTEX, vertex("", "gl_ClipDistance[0] = 1.0;"), FRAGMENT, fragment("", "1.0"))).traits();
        harness.link(harness.program(withPlainVertex(FRAGMENT, FS)));
        final long hash = ProgramStages.contentHash(harness.executable.stages, spec.get(), linked.traits());
        assertEquals(hash, ProgramStages.contentHash(harness.executable.stages, spec.get(), linked.traits()));
        assertNotEquals(hash, ProgramStages.contentHash(harness.executable.stages, new LayoutSpec(spec.get().set1(), spec.get().set0()), linked.traits()));
        assertNotEquals(hash, ProgramStages.contentHash(harness.executable.stages, spec.get(), otherTraits));
        assertNotEquals(hash, ProgramStages.contentHash(vertexOnly, spec.get(), linked.traits()));
    }

    @Test
    void aPointSizeIsWrittenWhereTheDeviceNeedsOne() {
        final ProgramStages plain = stages(harness.link(harness.program(VERTEX, VS)));
        assertEquals(List.of(4f, 0f), List.of(plain.pointSize(true, 4f), plain.pointSize(false, 1f)));
        final ProgramStages writes = stages(harness.link(harness.program(VERTEX, vertex("", "gl_PointSize = 3.0;"))));
        assertEquals(List.of(0f, 1f, 4f), List.of(writes.pointSize(true, 4f), writes.pointSize(false, 1f), writes.pointSize(false, 4f)));
        try (LinkHarness h = new LinkHarness(TestCaps.without(DeviceFeature.MAINTENANCE_5))) {
            assertEquals(1f, stages(h.link(h.program(VERTEX, VS))).pointSize(false, 1f), "an unwritten size is undefined");
        }
    }

    @Test
    void anEmitBehindAMacroIsRemapped() {
        final EditedSource source = EditedSource.preprocess("#version 460 core\n#define EMIT EmitVertex()\nlayout(points) in;\nlayout(points, max_vertices = 1) out;\nvoid main() { EMIT; }\n", GEOMETRY);
        assertTrue(source.remapClipZ());
        assertTrue(source.apply().contains("gl_Position.z"));
    }

    private static int clipZRemaps(LinkHarness h, ShaderType stage) {
        final IntBuffer words = h.executable.stages[stage.ordinal()].spirv.asIntBuffer();
        int count = 0;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) == Spv.SpvOpConstant && words.get(i + 3) == Float.floatToRawIntBits(0.5f)) count++;
        }
        return count;
    }

    @Test
    void theRemappedDepthAndTheClipPlanesFitOneStage() {
        try (LinkHarness h = new LinkHarness(TestCaps.without(DeviceFeature.DEPTH_CLIP_CONTROL))) {
            final ShaderType last = GEOMETRY;
            final Linked linked = h.link(h.program(withPlainVertex(last, GS.replace("EmitVertex();", "gl_ClipDistance[0] = 1.0; EmitVertex();"))));
            assertEquals(List.of(0, 1), List.of(clipZRemaps(h, VERTEX), clipZRemaps(h, last)));
            final ByteBuffer variant = linked.variants().lastSpirv(false, 1);
            try {
                assertEquals(1, SpirvPatcher.remap(variant, new VulkanBindingPolicy(), last.id).clipDistances());
            } finally {
                memFree(variant);
            }
        }
    }

    @Test
    void aSourceReplacedAfterCompilingCannotBeRecompiledForTheProgram() {
        try (LinkHarness h = new LinkHarness(TestCaps.without(DeviceFeature.DEPTH_CLIP_CONTROL))) {
            final int id = h.program(withPlainVertex(GEOMETRY, GS));
            h.compiler.source(h.objects.stagesOrFailLink(h.objects.program(id))[VERTEX.ordinal()], VS.replace("1.0", "2.0"));
            assertTrue(h.rejection(id).contains("got a new source after it was compiled"));
        }
    }

    private static Arguments clips(int distances, String name, Object... shaders) {
        return arguments(name, distances, shaders);
    }

    static Stream<Arguments> clipDistances() {
        return Stream.of(
            clips(0, "none", VERTEX, VS),
            clips(3, "elements and a return", VERTEX, vertex("", "gl_ClipDistance[2] = 1.0; if (gl_VertexID > 1) return; gl_ClipDistance[0] = -1.0;")),
            clips(4, "the whole array", VERTEX, vertex("const int N = 4; out float gl_ClipDistance[N];", "gl_ClipDistance = float[N](1.0, 2.0, 3.0, 4.0);")),
            clips(8, "all eight in a loop", VERTEX, vertex("out float gl_ClipDistance[8];", "for (int i = 0; i < 8; i++) gl_ClipDistance[i] = 1.0;")),
            clips(1, "geometry", withPlainVertex(GEOMETRY, GS.replace("EmitVertex();", "gl_ClipDistance[0] = 1.0; EmitVertex();"))),
            clips(0, "only before the last stage", VERTEX, VS.replace("v_uv = a_pos.xy;", "v_uv = a_pos.xy; gl_ClipDistance[0] = 1.0;"), GEOMETRY, GS.replace("g_uv = v_uv[i];", "g_uv = v_uv[i] * gl_in[i].gl_ClipDistance[0];")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clipDistances")
    void theLastStageTellsHowManyClipDistancesItWrites(String name, int distances, Object[] shaders) {
        final Linked linked = harness.link(harness.program(shaders));
        assertEquals(distances, linked.traits().clipDistances());
        assertEquals((1 << distances) - 1, stages(linked).clipDistanceMask());
        final ShaderType last = linked.traits().lastPreRaster();
        final ByteBuffer variant = linked.variants().lastSpirv(true, distances);
        try {
            assertEquals(locations(harness.reflect(last).outputs()), locations(reflect(variant, last).outputs()));
            assertEquals(distances, SpirvPatcher.remap(variant, new VulkanBindingPolicy(), last.id).clipDistances());
        } finally {
            memFree(variant);
        }
    }

    private static void onAFakeDevice(BiConsumer<LinkHarness, FakeDriver> test) {
        final FakeDriver fake = new FakeDriver();
        try (LinkHarness h = new LinkHarness(TestCaps.without(), fake.device())) {
            test.accept(h, fake);
        }
    }

    private static ProgramStages linked(LinkHarness h, int id) {
        h.linker.link(id, () -> false);
        return h.objects.program(id).executable.pipelineStages;
    }

    @Test
    void aVariantThatCannotBeBuiltIsThePlainProgram() {
        onAFakeDevice((h, fake) -> {
            final int id = h.program(withPlainVertex(FRAGMENT, fragment("", "1.0")));
            final ProgramStages plain = linked(h, id);
            fake.take();
            fake.fail("CreateShaderModule", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
            for (int i = 0; i < 2; i++) {
                assertThrows(VulkanException.class, () -> plain.fragmentVariant(XOR_ON_ZERO));
                assertThrows(VulkanException.class, () -> plain.lastStageModule(true, false));
            }
            assertEquals(4, fake.take().size(), "without memory each draw tries again");
            fake.fail("CreateShaderModule", VK10.VK_ERROR_UNKNOWN);
            Reflect.setStatic(Approximation.class, "reported", 0L);
            for (int i = 0; i < 2; i++) {
                assertSame(plain, plain.fragmentVariant(XOR_ON_ZERO));
            }
            assertEquals(1, fake.take().size(), "tried once");
            assertTrue(Reflect.<Long>getStatic(Approximation.class, "reported") != 0L, "not reported");
            for (int i = 0; i < 2; i++) {
                assertEquals(plain.module(VERTEX), plain.lastStageModule(true, false));
            }
            assertEquals(1, fake.take().size(), "tried once");
            h.linker.release(h.objects.deleteProgram(id, false));
        });
    }

    @Test
    void anOutputThatCannotBeLoweredIsDrawnWithoutTheLogicOp() {
        final String fs = "#version 440 core\nlayout(location = 0, component = 0) out vec2 a; layout(location = 0, component = 2) out vec2 b;\nvoid main() { a = b = vec2(1.0); }\n";
        final ProgramStages stages = stages(harness.link(harness.program(withPlainVertex(FRAGMENT, fs))));
        Reflect.setStatic(Approximation.class, "reported", 0L);
        assertSame(stages, stages.fragmentVariant(XOR_ON_ZERO));
        assertTrue(Reflect.<Long>getStatic(Approximation.class, "reported") != 0L);
        Reflect.setStatic(Approximation.class, "reported", 0L);
        assertEquals(List.of(), stages.endVariants());
    }

    @Test
    void aProgramWithoutAFragmentShaderIsItsOwnVariant() {
        final ProgramStages stages = stages(harness.link(harness.program(VERTEX, VS)));
        assertSame(stages, stages.fragmentVariant(XOR_ON_ZERO));
        assertThrows(IllegalStateException.class, () -> TestStages.compute(null, 7L).fragmentVariant(XOR_ON_ZERO));
    }

    private static List<Long> destroyedModules(FakeDriver fake) {
        return fake.take().stream().filter(call -> call.startsWith("DestroyShaderModule ")).map(call -> Long.valueOf(call.substring(20))).filter(module -> module != 0L).sorted().toList();
    }

    private static List<Long> lastStages(ProgramStages stages) {
        return List.of(stages.lastStageModule(true, false), stages.lastStageModule(false, true), stages.lastStageModule(true, true));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"deleted", "linked again", "no longer in use after a failed link"})
    void whatIsBuiltOnDemandIsBuiltOnceAndEndsWithItsProgram(String end) {
        onAFakeDevice((h, fake) -> {
            final int id = h.program(VERTEX, vertex("", "gl_ClipDistance[1] = 1.0;"), FRAGMENT, fragment("", "1.0"));
            final ProgramStages plain = linked(h, id);
            final ProgramStages variant = plain.fragmentVariant(XOR_ON_ZERO);
            assertSame(variant, plain.fragmentVariant(XOR_ON_ZERO));
            assertSame(plain, plain.fragmentVariant(0L));
            assertSame(plain.layout.set0(), variant.layout.set0());
            assertSame(plain.layout.set1(), variant.layout.set1());
            assertThrows(IllegalStateException.class, () -> variant.fragmentVariant(XOR_ON_THREE));
            final List<Long> modules = new ArrayList<>(List.of(plain.module(VERTEX), plain.module(FRAGMENT), variant.module(FRAGMENT)));
            modules.addAll(lastStages(plain));
            assertEquals(6, Set.copyOf(modules).size(), modules.toString());
            for (ProgramStages stages : List.of(plain, variant)) {
                assertEquals(modules.subList(3, 6), lastStages(stages));
            }
            assertEquals(modules.get(0), variant.lastStageModule(false, false));
            assertEquals(List.of(), destroyedModules(fake));
            final VulkanProgram program = h.objects.program(id);
            h.linker.noLongerCurrent(program);
            assertEquals(List.of(), h.released, "a linked program can be used again");
            switch (end) {
                case "deleted" -> h.linker.release(h.objects.deleteProgram(id, false));
                case "linked again" -> linked(h, id);
                default -> {
                    program.linked = false;
                    h.linker.noLongerCurrent(program);
                }
            }
            assertEquals(List.of(plain, variant), h.released);
            modules.sort(null);
            assertEquals(modules, destroyedModules(fake));
            for (long key : new long[] {XOR_ON_ZERO, XOR_ON_THREE}) {
                assertThrows(IllegalStateException.class, () -> plain.fragmentVariant(key));
            }
            assertThrows(IllegalStateException.class, () -> variant.lastStageModule(true, false));
            if (end.equals("linked again")) h.linker.release(h.objects.deleteProgram(id, false));
        });
    }

    @Test
    void onlyAFailedLinkAsksWhetherTheProgramIsCurrent() {
        final int id = harness.program(FRAGMENT, FS);
        final VulkanProgram program = harness.objects.program(id);
        final ProgramExecutable old = program.executable = new ProgramExecutable();
        final AtomicInteger asked = new AtomicInteger();
        final BooleanSupplier current = () -> {
            assertTrue(Thread.holdsLock(program.linkLock) && !program.infoLog.isEmpty());
            return asked.incrementAndGet() == 1;
        };
        harness.linker.link(id, current);
        assertEquals(1, asked.get());
        assertSame(old, program.executable, "the draws go on with it");
        program.executable = null;
        harness.linker.release(program);
        harness.linker.link(id, current);
        assertEquals(1, asked.get());
    }
}
