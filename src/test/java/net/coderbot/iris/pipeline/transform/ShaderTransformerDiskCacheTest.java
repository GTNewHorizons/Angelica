package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.ClipTestSupport;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import net.coderbot.iris.pipeline.transform.parameter.ComputeParameters;
import net.coderbot.iris.pipeline.transform.parameter.TextureStageParameters;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class ShaderTransformerDiskCacheTest {
    private static final String VERTEX = "#version 330 core\nvoid main(){ gl_Position = vec4(0.0); }";
    private static final String FRAGMENT = "#version 330 core\nvoid main(){ gl_FragColor = vec4(1.0); }";
    private static final String COMPUTE = String.join("\n",
        "#version 330 core",
        "layout(local_size_x = 8) in;",
        "out vec4 unused;",
        "void main(){ unused = vec4(float(gl_GlobalInvocationID.x)); }",
        "");

    @TempDir
    Path dir;

    private int savedMaxGlsl;

    @BeforeEach
    void setUp() throws Exception {
        TransformTestSupport.clearCaches();
        savedMaxGlsl = TransformTestSupport.pinGlslVersion(460);
        ShaderDiskCache.configure(dir, "t");
    }

    @AfterEach
    void tearDown() throws Exception {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
        TransformTestSupport.restoreGlslVersion(savedMaxGlsl);
    }

    private static EnumMap<PatchShaderType, String> compositeInputs() {
        final EnumMap<PatchShaderType, String> inputs = new EnumMap<>(PatchShaderType.class);
        inputs.put(PatchShaderType.VERTEX, VERTEX);
        inputs.put(PatchShaderType.GEOMETRY, null);
        inputs.put(PatchShaderType.TESS_CONTROL, null);
        inputs.put(PatchShaderType.TESS_EVAL, null);
        inputs.put(PatchShaderType.FRAGMENT, FRAGMENT);
        return inputs;
    }

    private static TextureStageParameters compositeParams() {
        return new TextureStageParameters(Patch.COMPOSITE, TextureStage.COMPOSITE_AND_FINAL, null);
    }

    @Test
    void compositeDiskHitSkipsTransform() {
        assertNotNull(TransformPatcher.patchComposite(VERTEX, null, FRAGMENT));
        TransformTestSupport.clearCaches();

        ShaderDiskCache.putStrings(ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), compositeParams()), Map.of("VERTEX", "POISON-V", "FRAGMENT", "POISON-F"));

        final Map<PatchShaderType, String> out = TransformPatcher.patchComposite(VERTEX, null, FRAGMENT);
        assertEquals("POISON-V", out.get(PatchShaderType.VERTEX));
        assertEquals("POISON-F", out.get(PatchShaderType.FRAGMENT));
    }

    @Test
    void computeDiskHitSkipsTransform() {
        assertNotNull(TransformPatcher.patchCompute("shadowcomp", COMPUTE, null, null));
        TransformTestSupport.clearCaches();

        final EnumMap<PatchShaderType, String> inputs = new EnumMap<>(PatchShaderType.class);
        inputs.put(PatchShaderType.COMPUTE, COMPUTE);
        ShaderDiskCache.putStrings(ShaderTransformer.diskKey(Patch.COMPUTE, inputs, new ComputeParameters(Patch.COMPUTE, null, null)), Map.of("COMPUTE", "POISON-C"));

        assertEquals("POISON-C", TransformPatcher.patchCompute("shadowcomp", COMPUTE, null, null));
    }

    @Test
    void keyChangesWithGlslVersion() throws Exception {
        final String before = ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), compositeParams()).hex();
        Reflect.setStatic(RenderSystem.class, "maxGlslVersion", 330);
        final String after = ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), compositeParams()).hex();
        assertNotEquals(before, after);
    }

    @Test
    void keyChangesWithClipEmulationAndClipDiscard() {
        final InputAvailability avail = InputAvailability.of(true, true);
        final AttributeParameters unclipped = new AttributeParameters(Patch.ATTRIBUTES, false, false, avail, false, Instancing.NONE, false, false);
        final AttributeParameters clipped = new AttributeParameters(Patch.ATTRIBUTES, false, false, avail, false, Instancing.NONE, false, true);
        final String nativeKey;
        try (var ignored = ClipTestSupport.emulation(false)) {
            nativeKey = ShaderTransformer.diskKey(Patch.ATTRIBUTES, compositeInputs(), unclipped).hex();
        }
        try (var ignored = ClipTestSupport.emulation(true)) {
            final String emulatedKey = ShaderTransformer.diskKey(Patch.ATTRIBUTES, compositeInputs(), unclipped).hex();
            final String clippedKey = ShaderTransformer.diskKey(Patch.ATTRIBUTES, compositeInputs(), clipped).hex();
            assertNotEquals(nativeKey, emulatedKey);
            assertNotEquals(emulatedKey, clippedKey);
        }
    }

    private static String terrainKey(boolean chunkFade) {
        return ShaderTransformer.diskKey(Patch.CELERITAS_TERRAIN, compositeInputs(), new CeleritasTerrainParameters(Patch.CELERITAS_TERRAIN, new IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES, chunkFade)).hex();
    }

    @Test
    void keyChangesWithChunkFade() {
        assertNotEquals(terrainKey(false), terrainKey(true));
    }

    private static Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> textureMap(int capacity) {
        final Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> m = new Object2ObjectOpenHashMap<>(capacity);
        m.put(new Tri<>("colortex0", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL), "a.png");
        m.put(new Tri<>("noisetex", TextureType.TEXTURE_3D, TextureStage.GBUFFERS_AND_SHADOW), "b.png");
        m.put(new Tri<>("gaux1", TextureType.TEXTURE_1D, TextureStage.DEFERRED), "c.png");
        return m;
    }

    @Test
    void keyIgnoresTextureMapIterationOrder() {
        final Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> m1 = textureMap(16);
        Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> m2 = null;
        for (int capacity = 32; capacity <= (1 << 20) && m2 == null; capacity <<= 1) {
            final Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> candidate = textureMap(capacity);
            if (!new ArrayList<>(m1.keySet()).equals(new ArrayList<>(candidate.keySet()))) m2 = candidate;
        }
        assertNotNull(m2, "no capacity produced a different iteration order");
        assertNotEquals(new ArrayList<>(m1.keySet()), new ArrayList<>(m2.keySet()));
        assertEquals(m1, m2);

        final String h1 = ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), new TextureStageParameters(Patch.COMPOSITE, TextureStage.COMPOSITE_AND_FINAL, m1)).hex();
        final String h2 = ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), new TextureStageParameters(Patch.COMPOSITE, TextureStage.COMPOSITE_AND_FINAL, m2)).hex();
        assertEquals(h1, h2);
    }

    @Test
    void keyDistinguishesEachBackendTransformFlag() {
        final RenderBackend original = BackendManager.RENDER_BACKEND;
        final HashSet<String> keys = new HashSet<>();
        try {
            for (int bits = 0; bits < 8; bits++) {
                final RenderBackend backend = mock(RenderBackend.class, delegatesTo(original));
                doReturn((bits & 1) != 0).when(backend).requiresSamplerAliasDedup();
                doReturn((bits & 2) != 0).when(backend).requiresLocalZeroInit();
                doReturn((bits & 4) != 0).when(backend).supportsGraphicsStageStorageWrites();
                Reflect.setStaticFinal(BackendManager.class, "RENDER_BACKEND", RenderBackend.class, backend);
                keys.add(ShaderTransformer.diskKey(Patch.COMPOSITE, compositeInputs(), compositeParams()).hex());
            }
        } finally {
            Reflect.setStaticFinal(BackendManager.class, "RENDER_BACKEND", RenderBackend.class, original);
        }
        assertEquals(8, keys.size());
    }
}
