package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.stream.Stream;

import static net.coderbot.iris.pipeline.transform.TransformTestSupport.norm;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RwImageStoreExtractorTest {

    @AfterEach
    void clearImageRegistry() {
        RwImageStoreExtractor.setActiveCustomImages(null);
    }

    private static final String MINIMAL_VOX_VSH = String.join("\n",
        "#version 460 core",
        "#extension GL_ARB_shader_image_load_store : enable",
        "in vec4 iris_Vertex;",
        "in vec4 iris_Color;",
        "in vec4 iris_MultiTexCoord0;",
        "in vec3 iris_Normal;",
        "attribute vec4 mc_Entity;",
        "attribute vec4 at_midBlock;",
        "writeonly uniform uimage3D voxel_img;",
        "out vec2 texCoord;",
        "flat out int mat;",
        "uniform mat4 gbufferModelView;",
        "void main() {",
        "    texCoord = iris_MultiTexCoord0.xy;",
        "    mat = int(mc_Entity.x + 0.5);",
        "    gl_Position = vec4(iris_Vertex.xyz, 1.0);",
        "    if (gl_VertexID % 4 == 0) {",
        "        imageStore(voxel_img, ivec3(at_midBlock.xyz), uvec4(uint(mat), 0u, 0u, 0u));",
        "    }",
        "}",
        "");

    private static final String NO_IMAGESTORE_VSH = String.join("\n",
        "#version 460 core",
        "in vec4 iris_Vertex;",
        "void main() { gl_Position = iris_Vertex; }",
        "");

    private static final String ATOMIC_RESULT_VSH = String.join("\n",
        "#version 460 core",
        "layout(r32i) uniform iimage2D counter_img;",
        "void main() {",
        "    int previous = imageAtomicCompSwap(counter_img, ivec2(0), 0, -1);",
        "    if (previous == 0) {",
        "        imageAtomicAdd(counter_img, ivec2(1), 1);",
        "    }",
        "    gl_Position = vec4(0.0);",
        "}",
        "");

    static Stream<Arguments> undetected() {
        return Stream.of(Arguments.of("no imageStore", NO_IMAGESTORE_VSH), Arguments.of("null input", null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("undetected")
    void detection_returnsNull(String what, String source) {
        assertNull(RwImageStoreExtractor.tryExtract(source, PatchShaderType.VERTEX, "shadow"));
    }

    private static Arguments has(String what, String needle) {
        return Arguments.of(what, false, needle, true);
    }

    private static Arguments lacks(String what, String needle) {
        return Arguments.of(what, false, needle, false);
    }

    private static Arguments hasNorm(String what, String needle) {
        return Arguments.of(what, true, needle, true);
    }

    private static Arguments lacksNorm(String what, String needle) {
        return Arguments.of(what, true, needle, false);
    }

    private static void assertSource(String source, boolean normalized, String needle, boolean present) {
        final String haystack = normalized ? norm(source) : source;
        assertEquals(present, haystack.contains(needle), () -> (present ? "missing: " : "unexpected: ") + needle + "\n\n" + source);
    }

    @Test void minimalVox_resultBasics() {
        final var result = RwImageStoreExtractor.tryExtract(MINIMAL_VOX_VSH, PatchShaderType.VERTEX, "shadow");
        assertNotNull(result);
        assertTrue(result.writtenImages().contains("voxel_img"));
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, result.mode());
    }

    @Test void compute_ssboBindingDoesNotCollideWithShaderpackSlots() {
        assertTrue(RwImageStoreExtractor.VG_VBUF_SSBO_BINDING > PerFrameBlockInjector.PER_FRAME_BLOCK_BINDING, "VG_VBUF_SSBO_BINDING must sit above shaderpack buffer.N slots 0-12 and the Angelica blocks at 14/15; got " + RwImageStoreExtractor.VG_VBUF_SSBO_BINDING);
    }

    @Test void compute_hoistsAttributeDependentGlobalInitializers() {
        final String vsh = celeritasVox("void main() {", "float tAmin = fract(at_midBlock.y);\nvec4 iris_Entity = vec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0, 1.0);\nvoid main() {");
        final String s = RwImageStoreExtractor.tryExtract(vsh, PatchShaderType.VERTEX, "CELERITAS_TERRAIN").computeSource();
        final String n = norm(s);
        assertFalse(n.contains("vec4 iris_Entity = "), "global initializers evaluate before the dispatch main decodes attributes; must be stripped");
        assertTrue(n.contains("iris_Entity = vec4 ( int ( mc_Entity >> 1u"), "every stripped initializer must be re-emitted as an assignment, not just the first");
        assertTrue(n.contains("tAmin = fract ( at_midBlock . y"), "every stripped initializer must be re-emitted as an assignment, not just the first");
        assertTrue(n.indexOf("_vg_body ( ) {") < n.indexOf("iris_Entity = vec4 ( int ( mc_Entity >> 1u"), "the assignment must run inside the body, after the attribute decode");
        assertTrue(n.indexOf("tAmin = fract") < n.indexOf("iris_Entity = vec4"), "hoisted assignments must keep declaration order");
    }

    @Test void compute_keepsUnsizedArrayInitializersInPlace() {
        final String vsh = celeritasVox("void main() {",
            "vec3[] tintA = vec3[](vec3(1.0), vec3(0.5));\nvec3 tintB[] = vec3[](vec3(1.0), vec3(0.5));\nvoid main() {");
        final String s = RwImageStoreExtractor.tryExtract(vsh, PatchShaderType.VERTEX, "CELERITAS_TERRAIN").computeSource();
        final String n = norm(s);
        assertTrue(n.contains("tintA = vec3 [ ] ("), "tintA: unsized array initializer must stay on the declaration");
        assertTrue(n.contains("tintB [ ] = vec3 [ ] ("), "tintB: unsized array initializer must stay on the declaration");
        assertTrue(n.indexOf("tintA =") == n.lastIndexOf("tintA ="), "tintA: initializer must not additionally be hoisted into the body");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
        "iris_Vertex,", "iris_Color,", "iris_MultiTexCoord0,", "iris_MultiTexCoord1,", "mc_midTexCoord,", "at_tangent,", "iris_Normal,", "mc_Entity,", "at_midBlock,",
        "a_PosId, vec3", "a_Color, vec4", "a_TexCoord, vec2", "a_LightCoord, uint",
        "mc_Entity, vec4", "mc_Entity, uint", "mc_midTexCoord, vec4", "mc_midTexCoord, vec2",
    })
    void knownAttributes_includeCanonicalsAndCeleritasTypings(String name, String type) {
        final var variants = RwImageStoreExtractor.CHUNK_VERTEX_ATTRS.get(name);
        assertNotNull(variants, "missing " + name);
        if (type != null) assertNotNull(variants.get(type), name + " has no " + type + " variant");
    }

    private static final String CELERITAS_PATCHED_VOX_VSH = String.join("\n",
        "#version 460 core",
        "#extension GL_ARB_shader_image_load_store : enable",
        "",
        "#ifdef USE_VERTEX_COMPRESSION",
        "in uvec4 a_PosId;",
        "in vec4 a_Color;",
        "in vec2 a_TexCoord;",
        "in ivec2 a_LightCoord;",
        "void _vert_init() {",
        "    uint dummy = a_PosId.w;",
        "}",
        "#else",
        "in vec3 a_PosId;",
        "in vec4 a_Color;",
        "in vec2 a_TexCoord;",
        "in uint a_LightCoord;",
        "void _vert_init() {",
        "    vec3 p = a_PosId;",
        "}",
        "#endif",
        "",
        "vec3 _vert_position;",
        "vec2 _vert_tex_diffuse_coord;",
        "ivec2 _vert_tex_light_coord;",
        "vec4 _vert_color;",
        "uint _draw_id;",
        "uint _material_params;",
        "",
        "in uint mc_Entity;",
        "in vec2 mc_midTexCoord;",
        "in vec3 iris_Normal;",
        "in vec4 at_midBlock;",
        "",
        "writeonly uniform uimage3D voxel_img;",
        "",
        "uniform vec3 u_RegionOffset;",
        "out vec4 outColor;",
        "",
        "void main() {",
        "    _vert_init();",
        "    outColor = a_Color * vec4(iris_Normal, 1.0);",
        "    gl_Position = vec4(a_PosId + u_RegionOffset, 1.0);",
        "    if (mc_Entity > 0u) {",
        "        imageStore(voxel_img, ivec3(at_midBlock.xyz * 127.0), uvec4(mc_Entity, 0u, 0u, 0u));",
        "    }",
        "}",
        "");

    private static final String CELERITAS_VOX_IMAGE = "writeonly uniform uimage3D voxel_img;";
    private static final String CELERITAS_VOX_WRITE = "        imageStore(voxel_img, ivec3(at_midBlock.xyz * 127.0), uvec4(mc_Entity, 0u, 0u, 0u));";

    private static String celeritasVox(String... replacements) {
        String vsh = CELERITAS_PATCHED_VOX_VSH;
        for (int i = 0; i < replacements.length; i += 2) {
            assertTrue(vsh.contains(replacements[i]), replacements[i]);
            vsh = vsh.replace(replacements[i], replacements[i + 1]);
        }
        return vsh;
    }

    @Test void celeritas_tryExtractProducesComputeSource() {
        final var result = RwImageStoreExtractor.tryExtract(CELERITAS_PATCHED_VOX_VSH, PatchShaderType.VERTEX, "CELERITAS_TERRAIN");
        assertNotNull(result);
        assertTrue(result.computeSource().startsWith("// _vg_mode: chunk\n"), "compute source must be built for celeritas-patched VSH");
        assertTrue(result.writtenImages().contains("voxel_img"));
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, result.mode());
    }

    @Test void celeritas_headerGlobalsAreDeclaredInTheCompute() {
        final String s = RwImageStoreExtractor.tryExtract(CELERITAS_PATCHED_VOX_VSH, PatchShaderType.VERTEX, "CELERITAS_TERRAIN").computeSource();
        for (String global : new String[]{"_vert_position", "_vert_tex_diffuse_coord", "_vert_color", "_vert_tex_light_coord", "_draw_id", "_material_params"}) {
            assertTrue(s.contains(global + " ;"), global + " should be declared by the celeritas header\n\n" + s);
        }
    }

    static Stream<Arguments> transformedTerrain() {
        return Stream.of(
            Arguments.of(new IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES, List.of("a_PosId", "a_Color", "a_TexCoord", "a_LightCoord")),
            Arguments.of(new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED, List.of("a_QuadData", "a_Position", "a_Color", "a_TexCoord", "a_LightCoord")),
            Arguments.of(new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED_STORAGE, List.of("a_QuadData", "a_Position", "a_Color", "a_TexCoord", "a_LightCoord")));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("transformedTerrain")
    void transformedTerrain_computeDefinesEachSymbolOnce(ChunkVertexType type, VertexFetchMode mode, List<String> globals) {
        final var result = TransformTestSupport.extractTerrainVoxelizer(type, mode);
        assertNotNull(result);
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, result.mode());
        final String compute = result.computeSource();
        final GLSLParser.Translation_unitContext root = ShaderParser.parseShader(compute).full();

        final long vertInits = GlslAstHelpers.collectAll(root, GLSLParser.Function_definitionContext.class).stream()
            .filter(f -> f.function_prototype().IDENTIFIER() != null && "_vert_init".equals(f.function_prototype().IDENTIFIER().getText())).count();
        assertEquals(1, vertInits, "_vert_init must be defined exactly once\n\n" + compute);
        assertTrue(norm(compute).contains("vec4 _get_rdh_factor ( ) { return"), "code inside the header's #ifdef regions must survive into the compute\n\n" + compute);
        for (String global : globals) {
            final long declared = GlslAstHelpers.collectAll(root, GLSLParser.Single_declarationContext.class).stream()
                .filter(d -> d.typeless_declaration() != null && d.typeless_declaration().IDENTIFIER() != null && global.equals(d.typeless_declaration().IDENTIFIER().getText())).count();
            assertEquals(1, declared, global + " must be declared exactly once\n\n" + compute);
        }
        assertEquals(RwImageStoreExtractor.RwExtractMode.CHUNK, RwImageStoreExtractor.parseSentinel(compute));
        if (mode != VertexFetchMode.ATTRIBUTES) {
            final String raster = result.strippedSource();
            assertFalse(compute.contains("_VertexData") || compute.contains("_vf_words"), compute);
            assertTrue(squash(compute).contains("_vg_vbuf.data["), "pulled reads come from the vertex buffer SSBO\n\n" + compute);
            assertFalse(compute.contains("_vg_unpack"), "no attribute-table unpack\n\n" + compute);
            assertTrue(raster.contains(mode == VertexFetchMode.PULLED ? "uniform usamplerBuffer u_VertexData;" : "_VertexData"), "raster keeps its vertex data\n\n" + raster);
            assertFalse(raster.contains("imageStore("), "raster still strips imageStore\n\n" + raster);
        }
    }

    private static final String MULTI_IMAGE_VSH = celeritasVox(
        CELERITAS_VOX_IMAGE, "writeonly uniform uimage2D wsr_img;\n" + CELERITAS_VOX_IMAGE + "\nwriteonly uniform uimage3D wsr_lod_img;",
        CELERITAS_VOX_WRITE, CELERITAS_VOX_WRITE + "\n        imageStore(wsr_img, ivec2(0), uvec4(0u));\n        imageStore(wsr_lod_img, ivec3(0), uvec4(0u));");

    private static final String NON_WRITEONLY_PREPARE_VSH = String.join("\n",
        "#version 460 core",
        "layout(r32i) uniform iimage2D endcrystal_img;",
        "uniform mat4 gbufferModelView;",
        "void main() {",
        "    ivec4 prev = imageLoad(endcrystal_img, ivec2(0, 0));",
        "    imageStore(endcrystal_img, ivec2(0, 0), ivec4(prev.x + 1));",
        "    gl_Position = vec4(0.0);",
        "}",
        "");

    @Test void nonWriteonlyImage_rasterKeepsReadonlyLoads() {
        final var result = RwImageStoreExtractor.tryExtract(NON_WRITEONLY_PREPARE_VSH, PatchShaderType.VERTEX, "prepare");
        assertNotNull(result);
        assertEquals(RwImageStoreExtractor.RwExtractMode.COMPOSITE_VSH, result.mode(), "no chunk attrs -> composite-vsh");
        final String r = result.strippedSource();
        assertTrue(r.contains("layout(r32i) readonly uniform iimage2D endcrystal_img;"), "raster keeps a readonly binding for its loads\n\n" + r);
        assertTrue(r.contains("imageLoad(endcrystal_img, ivec2(0, 0))"), "raster keeps the load\n\n" + r);
        assertFalse(r.contains("ivec4(0)"), "the load must not become a zero literal\n\n" + r);
        assertFalse(r.contains("imageStore("), "raster must have no imageStore call");
        assertTrue(result.computeSource().contains("imageStore"), result.computeSource());
    }

    private static final String COMPOSITE_VSH = String.join("\n",
        "#version 460 core",
        "writeonly uniform uimage2D state_img;",
        "uniform mat4 gl_ModelViewProjectionMatrix;",
        "void main() {",
        "    gl_Position = ftransform();",
        "    imageStore(state_img, ivec2(gl_VertexID, 0), uvec4(1u));",
        "}",
        "");

    @Test void compositeVsh_modeAndPrelude() {
        final var result = RwImageStoreExtractor.tryExtract(COMPOSITE_VSH, PatchShaderType.VERTEX, "composite");
        assertNotNull(result);
        assertEquals(RwImageStoreExtractor.RwExtractMode.COMPOSITE_VSH, result.mode());
        final String s = result.computeSource();
        assertTrue(s.startsWith("// _vg_mode: composite-vsh\n"), "sentinel comment on line 1\n\n" + s);
        assertTrue(s.contains("const vec4 _vg_quad[4]"), "quad table missing\n\n" + s);
        assertTrue(s.contains("#define gl_Vertex _vg_gl_vertex"));
        assertTrue(s.contains("#define gl_VertexID _vg_gl_vertex_id"));
        assertTrue(s.contains("vec4 iris_ftransform()"));
        assertTrue(s.contains("if (vid >= 4u) return;"));
    }

    private static final String COMPOSITE_FSH = String.join("\n",
        "#version 460 core",
        "writeonly uniform uimage2D out_img;",
        "in vec2 texcoord;",
        "out vec4 outColor;",
        "void main() {",
        "    ivec2 px = ivec2(gl_FragCoord.xy);",
        "    imageStore(out_img, px, uvec4(uint(px.x), uint(px.y), 0u, 0u));",
        "    outColor = vec4(0.0, 0.0, 0.0, 1.0);",
        "}",
        "");

    @Test void compositeFsh_modeAndPrelude() {
        final var result = RwImageStoreExtractor.tryExtract(COMPOSITE_FSH, PatchShaderType.FRAGMENT, "composite_fsh");
        assertNotNull(result);
        assertEquals(RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH, result.mode());
        final String s = result.computeSource();
        assertTrue(s.startsWith("// _vg_mode: composite-fsh\n"));
        assertTrue(s.contains("layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;"));
        assertTrue(s.contains("uniform ivec2 _vg_target_size;"));
        assertTrue(s.contains("#define gl_FragCoord _vg_gl_fragcoord_raw"));
        assertTrue(s.contains("vec2(px) + 0.5"));
    }

    private static final String ATOMIC_IMAGE_VSH = String.join("\n",
        "#version 460 core",
        "in vec4 iris_Vertex;",
        "in vec4 iris_Color;",
        "in vec4 iris_MultiTexCoord0;",
        "in vec3 iris_Normal;",
        "attribute vec4 mc_Entity;",
        "attribute vec4 at_midBlock;",
        "layout(r32ui) uniform uimage3D counter_img;",
        "void main() {",
        "    imageAtomicAdd(counter_img, ivec3(0, 0, 0), 1u);",
        "    gl_Position = vec4(0.0);",
        "}",
        "");

    @Test void imageAtomic_isClassifiedAsWrite() {
        final var result = RwImageStoreExtractor.tryExtract(ATOMIC_IMAGE_VSH, PatchShaderType.VERTEX, "atomic");
        assertNotNull(result);
        assertTrue(result.writtenImages().contains("counter_img"), "imageAtomicAdd must classify the image as written");
        assertFalse(result.strippedSource().contains("imageAtomicAdd("), "imageAtomic call must be stripped from raster");
    }

    private static final String MIXED_IMAGES_VSH = String.join("\n",
        "#version 460 core",
        "in vec4 iris_Vertex;",
        "in vec4 iris_Color;",
        "in vec4 iris_MultiTexCoord0;",
        "in vec3 iris_Normal;",
        "attribute vec4 mc_Entity;",
        "attribute vec4 at_midBlock;",
        "uniform image2D voxel_a;",
        "uniform iimage2D voxel_b;",
        "uniform uimage3D voxel_c;",
        "void main() {",
        "    vec4 a = imageLoad(voxel_a, ivec2(0));",
        "    ivec4 b = imageLoad(voxel_b, ivec2(0));",
        "    uvec4 c = imageLoad(voxel_c, ivec3(0));",
        "    imageStore(voxel_a, ivec2(0), a);",
        "    imageStore(voxel_b, ivec2(0), b);",
        "    imageStore(voxel_c, ivec3(0), c);",
        "    gl_Position = vec4(0.0);",
        "}",
        "");

    private static final String ATOMIC_NOT_WRITEONLY_VSH = celeritasVox(
        CELERITAS_VOX_IMAGE, "layout(r32i) uniform iimage2D endcrystal_img;",
        CELERITAS_VOX_WRITE, "        imageAtomicAdd(endcrystal_img, ivec2(0, 0), 1);");

    private static final String IRIS_INJECTED_MC_ENTITY_VSH = celeritasVox(
        "void main() {", "vec4 iris_Entity = vec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0, 1.0);\nvoid main() {",
        CELERITAS_VOX_WRITE, "        imageStore(voxel_img, ivec3(at_midBlock.xyz * 127.0), uvec4(iris_Entity.x, 0u, 0u, 0u));");

    private static final String IMAGE_STORE_AS_BRACELESS_IF_BODY_VSH = String.join("\n",
        "#version 460 core",
        "in vec4 iris_Vertex;",
        "in vec4 iris_Color;",
        "in vec4 iris_MultiTexCoord0;",
        "in vec3 iris_Normal;",
        "in uint mc_Entity;",
        "in vec2 mc_midTexCoord;",
        "in vec4 at_midBlock;",
        "writeonly uniform uimage3D voxel_img;",
        "void main() {",
        "    if (gl_VertexID % 4 == 0)",
        "        imageStore(voxel_img, ivec3(0), uvec4(0u));",
        "    gl_Position = vec4(iris_Vertex.xyz, 1.0);",
        "}",
        "");

    private static final String MIXED_ATOMIC_AND_STORE_VSH = celeritasVox(
        CELERITAS_VOX_IMAGE, "layout(r32i) uniform iimage2D dual_img;",
        CELERITAS_VOX_WRITE, "        imageStore(dual_img, ivec2(0), ivec4(42, 0, 0, 0));\n        imageAtomicAdd(dual_img, ivec2(1, 0), 1);");

    @Test void mixedAtomicAndStore_bothRewritten() {
        final var result = RwImageStoreExtractor.tryExtract(MIXED_ATOMIC_AND_STORE_VSH, PatchShaderType.VERTEX, "mixed_atom");
        assertNotNull(result);
        final String c = result.computeSource();
        final String nc = norm(c);
        assertFalse(nc.contains("imageAtomicAdd ("), "atomic call should be rewritten\n\n" + c);
        assertTrue(nc.contains("int _vg_prev = imageLoad ( dual_img"), "atomic call should be inlined as load+store on dual_img\n\n" + c);
        int storeCount = 0;
        int from = 0;
        while ((from = nc.indexOf("imageStore ( dual_img", from)) >= 0) { storeCount++; from++; }
        assertTrue(storeCount >= 2, "expected both the user's imageStore and the emulated imageStore on dual_img, got " + storeCount + ":\n\n" + c);
    }

    private static final String CENTROID_VSH = celeritasVox("out vec4 outColor;", "out vec4 outColor;\ncentroid out vec2 texCoord;");

    private static final String VARYINGS_VSH = celeritasVox("out vec4 outColor;", "out vec4 outColor;\nout vec2 texCoord;\nflat out int mat;");

    private static Stream<Arguments> rows(String source, PatchShaderType stage, boolean raster, Arguments... checks) {
        return Stream.of(checks).map(c -> {
            final Object[] a = c.get();
            return Arguments.of(a[0], source, stage, raster, a[1], a[2], a[3]);
        });
    }

    @SafeVarargs
    private static Stream<Arguments> concat(Stream<Arguments>... groups) {
        return Stream.of(groups).flatMap(g -> g);
    }

    static Stream<Arguments> extractedSourceChecks() {
        return concat(
            rows(ATOMIC_RESULT_VSH, PatchShaderType.VERTEX, true,
                hasNorm("atomic-initialized variable kept as zero", "int previous = 0;"),
                hasNorm("branch on atomic-initialized variable kept", "if (previous == 0)"),
                lacksNorm("no imageAtomic left in raster", "imageAtomic")),
            rows(VARYINGS_VSH, PatchShaderType.VERTEX, false,
                has("compute version", "#version 430 core"),
                has("workgroup size", "layout(local_size_x = 64) in;"),
                has("range base uniform", "uniform int _vg_rangeBase;"),
                has("range count uniform", "uniform int _vg_rangeCount;"),
                has("vertex total uniform", "uniform int _vg_vertexTotal;"),
                has("invocation base uniform", "uniform int _vg_invocationBase;"),
                has("ranges SSBO", "layout(std430, binding = " + RwImageStoreExtractor.VG_RANGES_SSBO_BINDING + ") readonly buffer _VgRanges { uvec2 r[]; } _vg_ranges;"),
                has("vertex id from the range table", "int id = int(_vg_ranges.r[_vg_lo].x + (_vg_g - _vg_ranges.r[_vg_lo].y));"),
                lacks("no start vertex uniform", "_vg_startVertex"),
                lacks("no vertex count uniform", "_vg_vertexCount"),
                has("VBO SSBO binds at the dedicated voxelization slot, not 0..12 which shaderpacks claim via buffer.N",
                    "layout(std430, binding = " + RwImageStoreExtractor.VG_VBUF_SSBO_BINDING + ") readonly buffer _VgVbuf"),
                has("original main renamed", "_vg_body"),
                lacksNorm("user-original main no longer named main", "void main ( ) { _vert_init"),
                has("synthesized main reads the invocation id", "gl_GlobalInvocationID"),
                has("synthesized main unpacks", "_vg_unpack(uint(id));"),
                has("synthesized main calls the body", "_vg_body();"),
                has("unpack reads a_Color", "a_Color = vec4(float(_vg_vbuf.data[base + 3u] & 0xFFu)"),
                lacksNorm("out qualifier stripped from varyings", "out vec2 texCoord"),
                hasNorm("varying becomes a global", "vec2 texCoord"),
                lacksNorm("flat is interface-only; a compute global carrying it does not compile", "flat"),
                hasNorm("flat varying still becomes a global", "int mat"),
                lacksNorm("a_PosId input declaration stripped", "in vec3 a_PosId"),
                lacksNorm("mc_Entity input declaration stripped", "in uint mc_Entity")),
            rows(MINIMAL_VOX_VSH, PatchShaderType.VERTEX, false,
                has("unpack reads iris_Vertex", "iris_Vertex = vec4(uintBitsToFloat(_vg_vbuf.data[base + 0u])"),
                has("unpack reads iris_Color", "iris_Color = vec4(float(_vg_vbuf.data[base + 3u] & 0xFFu)"),
                has("ATTRIBUTES-patch mc_Entity is delivered as vec4 raw", "mc_Entity = vec4(float(_vg_vbuf.data[base + 10u])")),
            rows(MINIMAL_VOX_VSH, PatchShaderType.VERTEX, true,
                lacks("no imageStore calls", "imageStore("),
                lacks("no writeonly image decls", "writeonly uniform uimage"),
                lacksNorm("no uimage3D voxel_img decl", "uniform uimage3D voxel_img"),
                has("keeps main", "main"),
                has("keeps a version directive", "#version"),
                has("preserves the user #extension directive", "#extension GL_ARB_shader_image_load_store")),
            rows(CENTROID_VSH, PatchShaderType.VERTEX, false,
                lacksNorm("centroid is interface-only", "centroid"),
                hasNorm("the varying still becomes a global", "vec2 texCoord")),
            rows(CELERITAS_PATCHED_VOX_VSH, PatchShaderType.VERTEX, false,
                has("uncompressed (live) a_PosId global", "vec3 a_PosId;"),
                has("a_Color global", "vec4 a_Color;"),
                has("a_TexCoord global", "vec2 a_TexCoord;"),
                has("a_LightCoord global", "uint a_LightCoord;"),
                has("mc_Entity global", "uint mc_Entity;"),
                has("mc_midTexCoord global", "vec2 mc_midTexCoord;"),
                has("iris_Normal global", "vec3 iris_Normal;"),
                has("at_midBlock global", "vec4 at_midBlock;"),
                has("unpack reads a_PosId", "a_PosId = vec3(uintBitsToFloat(_vg_vbuf.data[base + 0u])"),
                has("unpack reads a_TexCoord", "a_TexCoord = vec2(uintBitsToFloat(_vg_vbuf.data[base + 4u])"),
                has("unpack reads a_LightCoord", "a_LightCoord = _vg_vbuf.data[base + 6u]"),
                has("celeritas-typed mc_Entity is delivered as the raw packed uint", "mc_Entity = _vg_vbuf.data[base + 10u]"),
                has("mc_midTexCoord is an unnormalized ushort delivered raw by the vertex stage, so the compute prelude must not rescale it",
                    "mc_midTexCoord = vec2(float(_vg_vbuf.data[base + 7u] & 0xFFFFu),")),
            rows(CELERITAS_PATCHED_VOX_VSH, PatchShaderType.VERTEX, true,
                has("raster preserves the ifdef block", "#ifdef USE_VERTEX_COMPRESSION"),
                has("raster preserves the else branch", "#else"),
                has("raster preserves the endif", "#endif"),
                has("raster keeps the _vert_init definition the user's main calls", "void _vert_init()"),
                lacks("raster still strips imageStore", "imageStore("),
                lacksNorm("raster still strips the image decl", "uniform uimage3D voxel_img")),
            rows(MULTI_IMAGE_VSH, PatchShaderType.VERTEX, false,
                has("voxel_img is binding 0 (alphabetical-first)", "layout(binding = 0) writeonly uniform uimage3D voxel_img;"),
                has("wsr_img is binding 1", "layout(binding = 1) writeonly uniform uimage2D wsr_img;"),
                has("wsr_lod_img is binding 2", "layout(binding = 2) writeonly uniform uimage3D wsr_lod_img;")),
            rows(COMPOSITE_VSH, PatchShaderType.VERTEX, true,
                lacks("composite vsh raster has no imageStore", "imageStore("),
                lacks("composite vsh raster has no uimage2D decl", "uimage2D")),
            rows(COMPOSITE_FSH, PatchShaderType.FRAGMENT, true,
                lacks("composite fsh raster has no imageStore", "imageStore("),
                lacks("composite fsh raster has no uimage2D decl", "uimage2D"),
                hasNorm("composite fsh raster keeps user output", "out vec4 outColor")),
            rows(MIXED_IMAGES_VSH, PatchShaderType.VERTEX, true,
                has("image2D imageLoad replaced by vec4(0.0)", "vec4(0.0)"),
                has("iimage2D imageLoad replaced by ivec4(0)", "ivec4(0)"),
                has("uimage3D imageLoad replaced by uvec4(0u)", "uvec4(0u)")),
            rows(ATOMIC_NOT_WRITEONLY_VSH, PatchShaderType.VERTEX, false,
                lacks("imageAtomic-only image must not get writeonly qualifier", "writeonly uniform iimage2D endcrystal_img"),
                has("imageAtomic-only image decl still emitted in prelude", "uniform iimage2D endcrystal_img"),
                lacksNorm("imageAtomicAdd rewritten in compute output", "imageAtomicAdd ("),
                hasNorm("inline emulation loads the prior value from the original global", "int _vg_prev = imageLoad ( endcrystal_img"),
                hasNorm("inline emulation writes back to the original global", "imageStore ( endcrystal_img"),
                hasNorm("inline emulation computes prev + val", "ivec4 ( _vg_prev +")),
            rows(IRIS_INJECTED_MC_ENTITY_VSH, PatchShaderType.VERTEX, false,
                lacks("AST-declared uint mc_Entity emits no vec4 variant", "vec4 mc_Entity"),
                has("mc_Entity emitted as uint", "uint mc_Entity;"),
                lacks("AST-declared vec2 mc_midTexCoord emits no vec4 variant", "vec4 mc_midTexCoord"),
                has("mc_midTexCoord emitted as vec2", "vec2 mc_midTexCoord;")),
            rows(IMAGE_STORE_AS_BRACELESS_IF_BODY_VSH, PatchShaderType.VERTEX, true,
                lacks("imageStore removed", "imageStore("),
                hasNorm("if statement keeps a valid empty body after strip", "if (gl_VertexID % 4 == 0) ;")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("extractedSourceChecks")
    void extractedSource(String what, String source, PatchShaderType stage, boolean raster, boolean normalized, String needle, boolean present) {
        final var result = RwImageStoreExtractor.tryExtract(source, stage, "extract");
        assertNotNull(result);
        assertSource(raster ? result.strippedSource() : result.computeSource(), normalized, needle, present);
    }
}
