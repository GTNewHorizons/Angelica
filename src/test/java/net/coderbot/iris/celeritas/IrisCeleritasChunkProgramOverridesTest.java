package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@GLCoreTest
class IrisCeleritasChunkProgramOverridesTest {

    private final IrisCeleritasChunkProgramOverrides overrides = new IrisCeleritasChunkProgramOverrides();
    private final CeleritasTerrainPipeline pipeline = mock(CeleritasTerrainPipeline.class);
    private Object savedOptions, savedPackName;

    @BeforeEach
    void save() {
        savedOptions = Reflect.getStatic(ClientProxy.class, "CONFIG");
        savedPackName = Reflect.getStatic(Iris.class, "currentPackName");
        Reflect.setStatic(ClientProxy.class, "CONFIG", new SodiumGameOptions());
        Reflect.setStatic(Iris.class, "currentPackName", "pack");
        final CeleritasTerrainPipeline.PassInfo noSources = Reflect.construct(CeleritasTerrainPipeline.PassInfo.class);
        when(pipeline.getPassInfo(any())).thenReturn(noSources);
    }

    @AfterEach
    void restore() {
        Reflect.setStatic(ClientProxy.class, "CONFIG", savedOptions);
        Reflect.setStatic(Iris.class, "currentPackName", savedPackName);
        Reflect.setStatic(TerrainVertexFormats.class, "attributesPack", "");
        Reflect.setStatic(TerrainVertexFormats.class, "reloadPending", false);
    }

    @Test
    void theFirstDrawKeepsProgramsBuiltAtLoad() {
        overrides.prepareShaders(pipeline);
        final TerrainRenderPass solid = new TerrainRenderPass("solid", null, false, false, false, false, 0, ChunkMeshFormats.VANILLA_LIKE, QuadPrimitiveType.TRIANGULATED, Map.of());

        overrides.getProgramOverride(solid, null);

        assertEquals(IrisTerrainPass.VALUES.length, programs().size());
    }

    @Test
    void aFailedBuildIsLeftToTheFirstDraw() {
        when(pipeline.getPassInfo(IrisTerrainPass.GBUFFER_CUTOUT)).thenThrow(new IllegalStateException("link"));

        overrides.prepareShaders(pipeline);

        verify(pipeline, atLeastOnce()).getPassInfo(IrisTerrainPass.GBUFFER_CUTOUT);
        assertLeftToTheFirstDraw();
    }

    @Test
    void aVertexFormatFallbackIsLeftToTheFirstDraw() {
        assumeTrue(VertexFetchMode.select(TerrainVertexFormats.forShaders().getLayout()) == VertexFetchMode.PULLED, "no texture buffer vertex pulling");
        when(pipeline.getPassInfo(IrisTerrainPass.GBUFFER_CUTOUT)).thenThrow(Reflect.allocate(ProgramSamplers.OutOfTextureUnitsException.class));

        overrides.prepareShaders(pipeline);

        assertInstanceOf(IrisExtendedChunkVertexType.class, TerrainVertexFormats.forShaders());
        assertLeftToTheFirstDraw();
    }

    @Test
    void aPipelineWithoutTerrainProgramsFreesTheOldOnes() {
        final IrisCeleritasShaderProvider provider = new IrisCeleritasShaderProvider();
        final GlProgram<?> old = mock(GlProgram.class);
        final Map<IrisTerrainPass, GlProgram<?>> built = Reflect.get(provider.getOverrides(), "programs");
        built.put(IrisTerrainPass.SHADOW, old);

        provider.prepareTerrainPrograms(null);

        verify(old).delete();
    }

    @Test
    void aNewPipelineBuildsItsTerrainPrograms() {
        final IrisShaderProvider savedProvider = IrisShaderProviderHolder.getProvider();
        final IrisCeleritasShaderProvider provider = mock(IrisCeleritasShaderProvider.class);
        final WorldRenderingPipeline world = mock(WorldRenderingPipeline.class);
        when(world.getCeleritasTerrainPipeline()).thenReturn(pipeline);
        final PipelineManager manager = new PipelineManager(dimension -> world);
        BlockRenderingSettings.INSTANCE.clearReloadRequired();
        IrisShaderProviderHolder.setProvider(provider);
        try {
            manager.preparePipeline("Overworld");
        } finally {
            IrisShaderProviderHolder.setProvider(savedProvider);
        }

        verify(provider).prepareTerrainPrograms(pipeline);
    }

    private void assertLeftToTheFirstDraw() {
        assertFalse(Reflect.<Boolean>get(overrides, "shadersCreated"));
        assertEquals(0, programs().size());
    }

    private Map<?, ?> programs() {
        return Reflect.get(overrides, "programs");
    }
}
