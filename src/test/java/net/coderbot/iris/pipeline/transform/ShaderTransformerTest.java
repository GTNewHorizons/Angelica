package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import net.coderbot.iris.pipeline.transform.parameter.TextureStageParameters;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.taumc.glsl.ShaderParser;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ShaderTransformerTest {

    private static boolean savedImageLoadStore;
    private static int savedMaxGlsl;

    @BeforeAll
    static void initShaderTransformer() {
        savedImageLoadStore = Reflect.getStatic(RenderSystem.class, "supportsImageLoadStore");
        Reflect.setStatic(RenderSystem.class, "supportsImageLoadStore", true);
        ShaderTransformer.clearCache();
        savedMaxGlsl = TransformTestSupport.pinGlslVersion(460);
    }

    @AfterAll
    static void restoreCapabilities() {
        Reflect.setStatic(RenderSystem.class, "supportsImageLoadStore", savedImageLoadStore);
        TransformTestSupport.restoreGlslVersion(savedMaxGlsl);
    }

    @BeforeEach
    void clearCaches() {
        TransformTestSupport.clearCaches();
    }

    @AfterEach
    void clearCandidates() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of());
    }

    private static int versionOf(String shader) {
        final Matcher m = Pattern.compile("#version\\s+(\\d+)").matcher(shader);
        assertTrue(m.find(), "no #version in\n\n" + shader);
        return Integer.parseInt(m.group(1));
    }

    private static final String PASSTHROUGH_VERTEX = "#version 330 core\nvoid main(){ gl_Position = vec4(0.0); }";

    private static Map<PatchShaderType, String> composite(String fragment) {
        final Map<PatchShaderType, String> out = TransformPatcher.patchComposite(PASSTHROUGH_VERTEX, null, fragment);
        assertNotNull(out);
        return out;
    }

    @Test
    void storageImageRewrite_hoistsEmittedVersion() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false)));
        final String fragment = String.join("\n",
            "#version 330 core",
            "uniform usampler3D voxel_sampler;",
            "void main(){ gl_FragColor = vec4(float(texelFetch(voxel_sampler, ivec3(0), 0).r)); }",
            "");

        final Map<PatchShaderType, String> out = composite(fragment);
        final String fsh = out.get(PatchShaderType.FRAGMENT);
        final String vsh = out.get(PatchShaderType.VERTEX);

        assertTrue(fsh.contains("imageLoad"), "fixture must actually exercise the rewrite\n\n" + fsh);
        assertFalse(fsh.contains("usampler3D voxel_sampler"), fsh);

        assertTrue(versionOf(fsh) >= 420, "injected imageLoad needs GLSL 420\n\n" + fsh);
        assertEquals(330, versionOf(vsh), "the vertex declares no candidate sampler and must not be inflated\n\n" + vsh);
    }

    @Test
    void filteredRead_doesNotHoistVersion() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false)));
        final String fragment = String.join("\n",
            "#version 330 core",
            "uniform usampler3D voxel_sampler;",
            "void main(){ gl_FragColor = vec4(float(texture(voxel_sampler, vec3(0.5)).r)); }",
            "");

        final Map<PatchShaderType, String> out = composite(fragment);
        final String fsh = out.get(PatchShaderType.FRAGMENT);

        assertTrue(fsh.contains("usampler3D voxel_sampler"), "rewrite must abort on a filtered read\n\n" + fsh);
        assertFalse(fsh.contains("imageLoad"), fsh);
        assertEquals(330, versionOf(fsh), fsh);
    }

    @Test
    void noCandidates_versionUnchanged() {
        final String fragment = "#version 330 core\nvoid main(){ gl_FragColor = vec4(1.0); }";

        final Map<PatchShaderType, String> out = composite(fragment);
        assertTrue(out.get(PatchShaderType.VERTEX).startsWith("#version 330 core\n"), out.get(PatchShaderType.VERTEX));
        assertTrue(out.get(PatchShaderType.FRAGMENT).startsWith("#version 330 core\n"), out.get(PatchShaderType.FRAGMENT));
    }

    @Test
    void computeStorageImageRewrite_hoistsEmittedVersion() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false)));
        final String compute = String.join("\n",
            "#version 330 core",
            "layout(local_size_x = 8) in;",
            "uniform usampler3D voxel_sampler;",
            "out vec4 unused;",
            "void main(){ unused = vec4(float(texelFetch(voxel_sampler, ivec3(gl_GlobalInvocationID), 0).x)); }",
            "");

        final String out = TransformPatcher.patchCompute("shadowcomp", compute, null, null);
        assertNotNull(out);
        assertTrue(out.contains("imageLoad"), "fixture must actually exercise the rewrite\n\n" + out);
        assertTrue(versionOf(out) >= 420, "injected imageLoad needs GLSL 420\n\n" + out);
    }

    @Test
    void packDeclaredImageTypeHoistsWithoutImageLoad() {
        final String fragment = String.join("\n",
            "#version 330 core",
            "layout(r16ui) readonly uniform uimage3D voxel_img;",
            "void main(){ gl_FragColor = vec4(float(imageSize(voxel_img).x)); }",
            "");

        final Map<PatchShaderType, String> out = composite(fragment);
        final String fsh = out.get(PatchShaderType.FRAGMENT);
        assertTrue(versionOf(fsh) >= 420, "uimage3D declaration alone must hoist to 420\n\n" + fsh);
    }

    @Test
    void computeIntegerSamplerBecomesStorageImage() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false)));
        final String compute = String.join("\n",
            "#version 460 core",
            "layout(local_size_x = 8) in;",
            "uniform usampler3D voxel_sampler;",
            "layout(r16ui) writeonly uniform uimage3D floodfill_img;",
            "void main() {",
            "    uint v = texelFetch(voxel_sampler, ivec3(gl_GlobalInvocationID), 0).x;",
            "    imageStore(floodfill_img, ivec3(gl_GlobalInvocationID), uvec4(v, 0u, 0u, 0u));",
            "}",
            "");
        final String out = TransformPatcher.patchCompute("shadowcomp", compute, null, null);
        assertNotNull(out);
        final String norm = TransformTestSupport.norm(out);
        assertFalse(norm.contains("usampler3D voxel_sampler"),
            "an integer sampler cannot be bound on SDL_GPU and must become a storage image\n\n" + out);
        assertTrue(norm.contains("uimage3D voxel_img"), "expected the rewritten storage image\n\n" + out);
        assertTrue(norm.contains("imageLoad ( voxel_img"), "texelFetch must become imageLoad\n\n" + out);
    }

    @Test
    void samplerAliasesSurvive_onNonSdlBackend() {
        assertFalse(BackendManager.RENDER_BACKEND.isSDLGPU(), "test backend must not be SDL-GPU for this to mean anything");
        final String vertex = "#version 330 core\nvoid main(){gl_Position = vec4(0.0);}";
        final String fragment = String.join("\n",
            "#version 330 core",
            "uniform sampler2D gtexture;",
            "in vec2 uv;",
            "void main(){ gl_FragColor = texture2D(gtexture, uv); }",
            "");

        final Map<PatchShaderType, String> transformed = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(transformed);
        final String out = transformed.get(PatchShaderType.FRAGMENT);
        assertNotNull(out);
        assertTrue(out.contains("gtexture"), "the pack's own sampler name must survive off SDL-GPU\n\n" + out);
    }

    private static final String IMAGE_STORE_FRAGMENT = String.join("\n",
        "#version 330 core",
        "layout(r16ui) writeonly uniform uimage3D voxel_img;",
        "in vec2 uv;",
        "void main(){",
        "    imageStore(voxel_img, ivec3(0), uvec4(1u, 0u, 0u, 0u));",
        "    gl_FragColor = vec4(uv, 0.0, 1.0);",
        "}",
        "");

    private static final String PLAIN_VERTEX = "#version 330 core\nout vec2 uv;\nvoid main(){ uv = vec2(0.5); gl_Position = vec4(0.0); }";

    @Test
    void extractedStageDropsItsArtifact() {
        final EnumMap<PatchShaderType, ShaderTransformer.StageArtifact> artifacts = new EnumMap<>(PatchShaderType.class);
        final Map<PatchShaderType, String> out = ShaderTransformer.transform(PLAIN_VERTEX, null, null, null, IMAGE_STORE_FRAGMENT, new TextureStageParameters(Patch.COMPOSITE, TextureStage.COMPOSITE_AND_FINAL, null), artifacts);
        assertNotNull(out);
        assertTrue(artifacts.containsKey(PatchShaderType.VERTEX) && artifacts.containsKey(PatchShaderType.FRAGMENT), "fixture must start with both artifacts");

        final EnumMap<PatchShaderType, String> result = new EnumMap<>(out);
        final String fragmentBefore = result.get(PatchShaderType.FRAGMENT);
        ShaderTransformer.extractRwImageStores(result, Patch.COMPOSITE, artifacts, image -> true);

        assertNotNull(result.get(PatchShaderType.COMPUTE), "fixture must actually exercise the extraction");
        assertFalse(fragmentBefore.equals(result.get(PatchShaderType.FRAGMENT)), "fixture must actually rewrite the fragment stage");
        assertFalse(artifacts.containsKey(PatchShaderType.FRAGMENT), "a rewritten stage must not keep the tree of its old text");
        assertTrue(artifacts.containsKey(PatchShaderType.VERTEX), "an untouched stage keeps its artifact");
    }

    @Test
    void survivingArtifactsMatchTheirSource() {
        final EnumMap<PatchShaderType, ShaderTransformer.StageArtifact> artifacts = new EnumMap<>(PatchShaderType.class);
        final Map<PatchShaderType, String> out = ShaderTransformer.transform(PLAIN_VERTEX, null, null, null, IMAGE_STORE_FRAGMENT, new TextureStageParameters(Patch.COMPOSITE, TextureStage.COMPOSITE_AND_FINAL, null), artifacts);
        assertNotNull(out);

        final EnumMap<PatchShaderType, String> result = new EnumMap<>(out);
        ShaderTransformer.extractRwImageStores(result, Patch.COMPOSITE, artifacts, image -> true);

        assertFalse(artifacts.isEmpty(), "fixture must leave at least one artifact to check");
        for (Map.Entry<PatchShaderType, ShaderTransformer.StageArtifact> e : artifacts.entrySet()) {
            final String body = result.get(e.getKey()).substring(e.getValue().headerLen());
            assertEquals(GlslTransformUtils.getFormattedShaderRebased(e.getValue().tree(), ""), body, "artifact tree must describe the emitted " + e.getKey() + " body");
        }
    }

    @Test
    void transformIsDeterministicUnderConcurrency() throws ExecutionException, InterruptedException {
        final String vertex = "#version 120\nvoid main(){gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;}";
        final String fragment = "#version 120\nvoid main(){gl_FragColor = vec4(1.0);}";

        ExecutorService exec = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Map<PatchShaderType, String>>> tasks = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                tasks.add(() -> TransformPatcher.patchComposite(vertex, null, fragment));
            }

            List<Future<Map<PatchShaderType, String>>> futures = exec.invokeAll(tasks);
            Map<PatchShaderType, String> first = futures.get(0).get();
            assertNotNull(first);

            for (Future<Map<PatchShaderType, String>> f : futures) {
                Map<PatchShaderType, String> r = f.get();
                assertEquals(first, r);
            }
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void formattedShaderIsParseable() {
        final String vertex = "#version 120\nvoid main(){gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;}";
        final String fragment = "#version 120\nvoid main(){gl_FragColor = vec4(1.0);}";

        Map<PatchShaderType, String> transformed = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(transformed);

        String v = transformed.get(PatchShaderType.VERTEX);
        String f = transformed.get(PatchShaderType.FRAGMENT);
        assertNotNull(v);
        assertNotNull(f);

        ShaderParser.parseShader(v);
        ShaderParser.parseShader(f);
    }

    private static final String ALIAS_VERTEX = "#version 120\nvarying vec4 res;\nvoid main() { res = gl_MultiTexCoord3; gl_Position = ftransform(); }\n";
    private static final String DECLARED_VERTEX = ALIAS_VERTEX.replace("varying", "attribute vec4 mc_midTexCoord;\nvarying").replace("gl_MultiTexCoord3", "mc_midTexCoord");
    private static final String ALIAS_FRAGMENT = "#version 120\nvarying vec4 res;\nvoid main() { gl_FragData[0] = res; }\n";

    private static Map<PatchShaderType, String> attributes(String vertex, String fragment, Instancing kind, InputAvailability inputs) {
        TransformTestSupport.clearCaches();
        return ShaderTransformer.transform(vertex, null, null, null, fragment, new AttributeParameters(Patch.ATTRIBUTES, false, false, inputs, false, kind));
    }

    private static Map<PatchShaderType, String> terrain(String vertex) {
        TransformTestSupport.clearCaches();
        return ShaderTransformer.transform(vertex, null, null, null, ALIAS_FRAGMENT, new CeleritasTerrainParameters(Patch.CELERITAS_TERRAIN));
    }

    @Test
    void terrainMultiTexCoord3EqualsDeclaredMidTexCoord() {
        assertEquals(terrain(DECLARED_VERTEX), terrain(ALIAS_VERTEX));
    }

    @ParameterizedTest
    @EnumSource(Instancing.class)
    void attributesMultiTexCoord3EqualsDeclaredMidTexCoord(Instancing kind) {
        for (InputAvailability inputs : InputAvailability.VALUES) {
            assertEquals(attributes(DECLARED_VERTEX, ALIAS_FRAGMENT, kind, inputs), attributes(ALIAS_VERTEX, ALIAS_FRAGMENT, kind, inputs), inputs.name());
        }
    }

    @Test
    void multiTexCoord3IsLeftAloneOutsideItsAlias() {
        final String both = DECLARED_VERTEX.replace("res = mc", "res = gl_MultiTexCoord3 + mc");
        final Map<PatchShaderType, String> out = attributes(both, ALIAS_FRAGMENT.replace("= res", "= res + gl_MultiTexCoord3"), Instancing.NONE, InputAvailability.BOTH);
        assertTrue(out.get(PatchShaderType.VERTEX).contains("gl_MultiTexCoord3"), () -> out.get(PatchShaderType.VERTEX));
        assertTrue(out.get(PatchShaderType.FRAGMENT).contains("gl_MultiTexCoord3"), () -> out.get(PatchShaderType.FRAGMENT));
        assertTrue(terrain(both).get(PatchShaderType.VERTEX).contains("gl_MultiTexCoord3"));
    }
}
