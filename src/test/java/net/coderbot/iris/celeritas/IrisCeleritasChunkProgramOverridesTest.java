package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.profiling.SlowDraws;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
    void aPipelineBuildsItsTerrainProgramsAndDeletesThemWithItself() {
        final IrisShaderProvider savedProvider = IrisShaderProviderHolder.getProvider();
        final IrisCeleritasShaderProvider provider = mock(IrisCeleritasShaderProvider.class);
        final WorldRenderingPipeline world = mock(WorldRenderingPipeline.class);
        when(world.getCeleritasTerrainPipeline()).thenReturn(pipeline);
        final PipelineManager manager = new PipelineManager(dimension -> world);
        BlockRenderingSettings.INSTANCE.clearReloadRequired();
        IrisShaderProviderHolder.setProvider(provider);
        try {
            manager.preparePipeline("Overworld");
            verify(provider, never()).deleteShaders();
            manager.destroyPipeline();
        } finally {
            IrisShaderProviderHolder.setProvider(savedProvider);
        }

        verify(provider).prepareTerrainPrograms(pipeline);
        verify(provider).deleteShaders();
    }

    private void useSources() {
        final Map<PatchShaderType, Optional<String>> sources = pipeline.getPassInfo(IrisTerrainPass.SHADOW).sources();
        sources.put(PatchShaderType.VERTEX, Optional.of(GlTestSupport.TRIVIAL_VS));
        sources.put(PatchShaderType.FRAGMENT, Optional.of(GlTestSupport.TRIVIAL_FS));
        when(pipeline.hasShadowPass()).thenReturn(true);
        when(pipeline.getCustomUniforms()).thenReturn(mock(CustomUniforms.class));
        when(pipeline.initUniforms(anyInt())).thenAnswer(call -> ProgramUniforms.builder("terrain", call.getArgument(0)));
    }

    private static Map<IrisTerrainPass, Integer> handles(IrisCeleritasChunkProgramOverrides overrides) {
        final Map<IrisTerrainPass, Integer> handles = new EnumMap<>(IrisTerrainPass.class);
        Reflect.<Map<IrisTerrainPass, GlProgram<?>>>get(overrides, "programs").forEach((pass, program) -> handles.put(pass, program.handle()));
        return handles;
    }

    @Test
    void terrainProgramsAreKeptForTheNextPipelineAndDeletedAfterTwoWithoutThem() {
        useSources();
        final IrisCeleritasShaderProvider provider = new IrisCeleritasShaderProvider();
        final IrisCeleritasChunkProgramOverrides used = provider.getOverrides();
        try {
            overrides.prepareShaders(pipeline);
            final Map<IrisTerrainPass, Integer> loadingScreen = handles(overrides);
            assertEquals(IrisTerrainPass.VALUES.length, Set.copyOf(loadingScreen.values()).size());
            overrides.deleteShaders();
            RetainedPrograms.afterPipelineBuilt();

            for (int i = 0; i < 2; i++) {
                provider.prepareTerrainPrograms(pipeline);
                RetainedPrograms.afterPipelineBuilt();
                assertEquals(loadingScreen, handles(used));
            }

            used.deleteShaders();
            RetainedPrograms.afterPipelineBuilt();
            for (int program : loadingScreen.values()) assertTrue(GLSMPrograms.glIsProgram(program));
            RetainedPrograms.afterPipelineBuilt();
            for (int program : loadingScreen.values()) assertFalse(GLSMPrograms.glIsProgram(program));
        } finally {
            overrides.deleteShaders();
            used.deleteShaders();
            RetainedPrograms.useConfiguration(null);
        }
    }

    @Test
    void earlyDrawsHaveTheStateOfTheTerrainPasses() {
        useSources();
        final ProgramSamplers samplers = mock(ProgramSamplers.class);
        when(pipeline.initTerrainSamplers(anyInt())).thenReturn(samplers);
        when(pipeline.initShadowSamplers(anyInt())).thenReturn(samplers);
        final GlFramebuffer framebuffer = mock(GlFramebuffer.class);
        when(framebuffer.colorFormats()).thenReturn(new int[] { GL11.GL_RGBA8, GL30.GL_R8 });
        when(framebuffer.depthFormat()).thenReturn(GL30.GL_DEPTH24_STENCIL8);
        final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(IrisTerrainPass.SHADOW);
        Reflect.set(info, "framebuffer", framebuffer);
        Reflect.set(info, "bufferBlendOverrides", List.of(new BufferBlendOverride(1, null)));
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", true);
        try {
            overrides.prepareShaders(pipeline);
            GlTestSupport.drainGlsmErrors();
            final List<SlowDraws.EarlyDraw> draws = overrides.earlyDraws(pipeline, new IrisExtendedChunkVertexType());
            assertEquals(List.copyOf(handles(overrides).values()), draws.stream().map(SlowDraws.EarlyDraw::program).toList());
            for (SlowDraws.EarlyDraw draw : draws) {
                final String blend = draw.state().program().equals("iris:celeritas-chunk-gbuffers_water") ? "SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ZERO / off" : "off";
                assertTrue(draw.state().text().startsWith("TRIANGLES; blend " + blend + "; mask rgba; targets RGBA8 R8 and DEPTH24_STENCIL8; vertex 0:"), draw.state().text());
                draw.state().draw(draw.program());
            }
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", false);
            overrides.deleteShaders();
            RetainedPrograms.useConfiguration(null);
        }
    }

    private void assertLeftToTheFirstDraw() {
        assertFalse(Reflect.<Boolean>get(overrides, "shadersCreated"));
        assertEquals(0, programs().size());
    }

    private Map<?, ?> programs() {
        return Reflect.get(overrides, "programs");
    }
}
