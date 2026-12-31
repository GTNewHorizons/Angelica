package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.api.terrain.TerrainRegionFilter;
import com.gtnewhorizons.angelica.api.terrain.TerrainRendering;
import com.gtnewhorizons.angelica.client.rendering.AngelicaFogService;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.rendering.culling.GpuTerrainCuller;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.TextureSamplers;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.rendering.culling.GpuCulling;
import com.gtnewhorizons.angelica.rendering.translucency.TranslucencyLayers;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import com.gtnewhorizons.angelica.rendering.voxelization.SdlShadowVoxelizationSink;
import com.gtnewhorizons.angelica.rendering.voxelization.ShadowVoxelizer;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import org.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import org.embeddedt.embeddium.impl.gl.shader.ShaderType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import org.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import org.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import org.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import org.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderBindingPoints;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class AngelicaChunkRenderer extends DefaultChunkRenderer {
    private static final int BLOCK_TEXTURE_UNIT = 0;
    private static final boolean GRAPHICS_STAGE_STORAGE_WRITES = RenderSystem.supportsGraphicsStageStorageWrites();
    private static final Tracy.ZoneId Z_CHUNK_BEGIN = Tracy.zoneId("chunkBegin", Tracy.COLOR_TERRAIN);
    private static final Tracy.ZoneId Z_CHUNK_ASSEMBLE_REGION = Tracy.zoneId("chunkAssembleRegion", Tracy.COLOR_TERRAIN);

    private GlProgram<ChunkShaderInterface> irisProgram;
    private boolean terrainSamplerBound;
    private final GpuTerrainCuller culler;
    private final SdlShadowVoxelizationSink shadowVoxelSink = new SdlShadowVoxelizationSink();
    private final ReusableCachedBatch gpuBatch = new ReusableCachedBatch();
    private final Reference2ObjectOpenHashMap<TerrainRenderPass, GlProgram<ChunkShaderInterface>[]> programsByPass = new Reference2ObjectOpenHashMap<>();

    private static final ShadowVoxelizer shadowVoxelizer = new ShadowVoxelizer();
    private static final Object SHADOW_VIEW = new Object();
    private static int loggedVoxelizationSkips;

    private final boolean individualDraws;

    public AngelicaChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration) {
        this(device, renderPassConfiguration, resolveBatchMode());
    }

    private AngelicaChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration, MultiDrawMode mode) {
        super(device, renderPassConfiguration, AngelicaFogService.INSTANCE, GLSMGlStateService.INSTANCE, new BatchAssembler(mode == MultiDrawMode.INDIRECT));
        this.individualDraws = mode == MultiDrawMode.INDIVIDUAL;
        this.culler = createCuller();

        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        if (provider != null) {
            provider.setRenderPassConfiguration(renderPassConfiguration);
        }
        if (!IrisShaderProviderHolder.isActive()) {
            renderPassConfiguration.getAllKnownRenderPasses().forEach(pass -> defaultProgram(pass, ChunkFogMode.SMOOTH));
        }
    }

    private static MultiDrawMode resolveBatchMode() {
        final MultiDrawMode configured = ClientProxy.options().advanced.multiDrawMode;
        final MultiDrawMode mode = MultiDrawModeResolver.resolve();

        if (BackendManager.RENDER_BACKEND.isIndirectRequired() && mode != MultiDrawMode.INDIRECT) {
            throw new IllegalStateException(
                "Indirect multi-draw was required by the backend but resolved mode is " + mode);
        }

        if (configured == MultiDrawMode.AUTO) {
            AngelicaMod.LOGGER.info("Multi-draw mode AUTO -> {}", mode);
        } else if (mode != configured) {
            if (mode == MultiDrawMode.INDIRECT) {
                AngelicaMod.LOGGER.info("Backend requires indirect draw; {} -> INDIRECT", configured);
            } else {
                AngelicaMod.LOGGER.warn("Indirect multi-draw not supported (requires GL 4.3 / ARB_multi_draw_indirect), falling back to Direct");
            }
        }

        return mode;
    }

    private enum VoxelizationSkip {
        NO_RENDER_LISTS("pass has no render lists"),
        NO_DEFERRED_PIPELINE("no deferred pipeline"),
        NO_VOXELIZATION_COMPUTE("pack declares no shadow voxelization");

        private final String message;

        VoxelizationSkip(String message) {
            this.message = message;
        }
    }

    private static void logVoxelizationSkipOnce(VoxelizationSkip reason) {
        final int bit = 1 << reason.ordinal();
        if ((loggedVoxelizationSkips & bit) != 0) return;
        loggedVoxelizationSkips |= bit;
        AngelicaMod.LOGGER.info("shadow voxelization skipped: {}", reason.message);
    }

    private static GpuTerrainCuller createCuller() {
        final GpuCulling.Availability availability = GpuCulling.availability();
        if (availability == GpuCulling.Availability.AVAILABLE) {
            AngelicaMod.LOGGER.info("Compute-driven chunk culling available, mode={}", GpuCulling.mode());
            return new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta());
        }
        AngelicaMod.LOGGER.warn("GPU culling unavailable ({}); terrain will use CPU culling", availability);
        return null;
    }

    @Override
    protected void begin(TerrainRenderPass pass) {
        if (Tracy.ENABLED) Tracy.beginZone(Z_CHUNK_BEGIN);
        try {
            final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();

            // Check if Iris shaders are active and we have an override
            if (provider != null && provider.isShadersEnabled()) {
                final GlProgram<ChunkShaderInterface> override = provider.getShaderOverride(pass);
                if (override != null) {
                    pass.startDrawing();
                    this.irisProgram = override;
                    this.activeProgram = override;
                    override.bind();
                    override.getInterface().setupState(pass);
                    bindPackTerrainSampler();
                    return;
                }
            }

            // Fall back to default shader
            this.irisProgram = null;
            beginDefault(pass);
            bindTerrainSampler();
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    @SuppressWarnings("unchecked")
    private GlProgram<ChunkShaderInterface> defaultProgram(TerrainRenderPass pass, ChunkFogMode mode) {
        GlProgram<ChunkShaderInterface>[] programs = this.programsByPass.get(pass);
        if (programs == null) {
            programs = (GlProgram<ChunkShaderInterface>[]) new GlProgram[ChunkFogMode.values().length];
            this.programsByPass.put(pass, programs);
        }
        GlProgram<ChunkShaderInterface> program = programs[mode.ordinal()];
        if (program == null) {
            program = compileProgram(new ChunkShaderOptions(List.of(mode), pass, this.renderPassConfiguration.terrainSampling()));
            programs[mode.ordinal()] = program;
        }
        return program;
    }

    private void beginDefault(TerrainRenderPass pass) {
        final ChunkShaderComponent.Factory<?> fog = this.environment.fogService().getFogMode();
        if (!(fog instanceof ChunkFogMode mode)) {
            super.begin(pass);
            return;
        }
        final GlProgram<ChunkShaderInterface> program = defaultProgram(pass, mode);
        pass.startDrawing();
        this.activeProgram = program;
        if (program != null) {
            program.bind();
            program.getInterface().setupState(pass);
            if (pass == AngelicaRenderPassConfiguration.TRANSLUCENT_PASS) TranslucencyLayers.INSTANCE.beginTerrainSplit(program.handle());
        }
    }

    @Override
    protected void end(TerrainRenderPass pass) {
        if (irisProgram != null) {
            endIrisPass(pass);
        } else {
            if (pass == AngelicaRenderPassConfiguration.TRANSLUCENT_PASS) TranslucencyLayers.INSTANCE.endTerrainSplit();
            super.end(pass);
        }
    }

    private void endIrisPass(TerrainRenderPass pass) {
        final GlProgram<ChunkShaderInterface> program = irisProgram;
        irisProgram = null;
        activeProgram = null;
        try {
            program.getInterface().restoreState();
        } finally {
            try {
                program.unbind();
            } finally {
                pass.endDrawing();
            }
        }
    }

    private void bindTerrainSampler() {
        if (SodiumGameOptions.usesTerrainTexelSnap()) {
            bindBlockSampler(TextureSamplers.getTerrainSampler(!ClientProxy.options().quality.texelSampling.isNearest(),
                SodiumGameOptions.resolvedAnisotropicFiltering()).getId());
        }
    }

    private void bindPackTerrainSampler() {
        bindBlockSampler(IrisSamplers.getTerrainSampler(SodiumGameOptions.resolvedAnisotropicFiltering()).getId());
    }

    private void bindBlockSampler(int id) {
        if (id != 0) {
            RenderSystem.bindSamplerToUnit(BLOCK_TEXTURE_UNIT, id);
            terrainSamplerBound = true;
        }
    }

    private void unbindTerrainSampler() {
        if (terrainSamplerBound) {
            RenderSystem.bindSamplerToUnit(BLOCK_TEXTURE_UNIT, 0);
            terrainSamplerBound = false;
        }
    }

    @Override
    public void delete(CommandList commandList) {
        super.delete(commandList);
        programsByPass.clear();

        if (culler != null) {
            culler.delete();
        }
        shadowVoxelSink.delete();

        unbindTerrainSampler();
    }

    @Override
    protected GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
        final ShaderConstants constants = options.constants();
        final TerrainRenderPass pass = options.pass();
        final Map<String, String> generatedSources = VertexFetchGenerator.sources(pass.vertexType(), pass.primitiveType().getVerticesPerPrimitive(), pass.vertexFetchMode(), this.enableLegacyGLPatches);
        final List<GlShader> loadedShaders = new ArrayList<>();

        try {
            loadedShaders.add(ShaderLoader.loadShader(ShaderType.VERTEX, "sodium:" + path + ".vsh", constants, generatedSources));
            loadedShaders.add(ShaderLoader.loadShader(ShaderType.FRAGMENT, "angelica:" + path + ".fsh", constants, generatedSources));

            final var builder = GlProgram.builder("sodium:chunk_shader");
            loadedShaders.forEach(builder::attachShader);
            if (pass.vertexFetchMode() == VertexFetchMode.ATTRIBUTES) {
                builder.bindAttributes(pass.vertexType().getLayout().vertex(), 0);
            }
            if (!this.enableLegacyGLPatches) {
                builder.bindFragmentData("fragColor", ChunkShaderBindingPoints.FRAG_COLOR);
            }
            return builder.link((shader) -> new TerrainShaderInterface(shader, options, this.environment));
        } finally {
            loadedShaders.forEach(GlShader::delete);
        }
    }

    @Override
    public void render(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                       TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (culler != null) {
            culler.beginRenderPass(matrices, renderLists, renderPass, occlusionCamera, camera, useBlockFaceCulling());
        }

        final int provokingVertex = GLSMQueries.glGetInteger(GL32.GL_PROVOKING_VERTEX);
        if (renderPass.primitiveType() == FirstVertexQuads.INSTANCE) GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION);
        try {
            voxelizeShadowTerrain(matrices, renderLists, renderPass, occlusionCamera, camera);
            super.render(matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
        } finally {
            try {
                if (irisProgram != null) endIrisPass(renderPass);
            } finally {
                GLSMDraws.glProvokingVertex(provokingVertex);
                unbindTerrainSampler();
                if (culler != null) culler.endPass();
            }
        }
    }

    @Override
    protected Object getRenderView() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered() ? SHADOW_VIEW : DEFAULT_VIEW;
    }

    @Override
    protected @Nullable CachedBatch getRegionBatch(CommandList commandList, RenderRegion region,
                                                   SectionRenderDataStorage storage, ChunkRenderList renderList,
                                                   CameraTransform occlusionCamera, TerrainRenderPass renderPass,
                                                   boolean useBlockFaceCulling,
                                                   SectionRenderDataStorage.BatchCacheParams cacheParams) {
        final TerrainRegionFilter regionFilter = TerrainRendering.getRegionFilter();
        if (regionFilter != null && !regionFilter.isVisible(region.getOriginX(), region.getOriginY(), region.getOriginZ())) {
            return null;
        }
        if (culler != null && culler.isComputeActiveThisPass()) {
            if (!GpuTerrainCuller.isPaged(region)) {
                final MultiDrawBatch batch = culler.batchForRegion(region);
                if (batch == null) return null;
                return this.gpuBatch.wrap(batch, prepareTessellation(commandList, region, renderPass, 0));
            }
            culler.unbindIndirectBuffer();
        }

        if (!Tracy.ENABLED) {
            return super.getRegionBatch(commandList, region, storage, renderList, occlusionCamera, renderPass,
                useBlockFaceCulling, cacheParams);
        }

        final CachedBatch before = storage.getCachedMultiDrawBatch(commandList, cacheParams);
        Tracy.beginZone(Z_CHUNK_ASSEMBLE_REGION);
        try {
            final CachedBatch cached = super.getRegionBatch(commandList, region, storage, renderList, occlusionCamera,
                renderPass, useBlockFaceCulling, cacheParams);
            if (cached != before) TerrainDrawStats.recordRebuild(renderPass.isSorted());
            for (CachedBatch page = cached; page != null; page = page.getNext()) {
                final MultiDrawBatch batch = page.getBatch();
                if (batch != null && !batch.isEmpty()) TerrainDrawStats.recordBatch(batch.size());
            }
            return cached;
        } finally {
            Tracy.endZone();
        }
    }

    @Override
    protected void executeBatch(CommandList commandList, MultiDrawBatch batch, GlTessellation tessellation, GlPrimitiveType primitiveType) {
        TerrainDrawStats.beginExecuteZone();
        try {
            if (individualDraws && batch instanceof DirectMultiDrawBatch direct) {
                IndividualDraws.execute(commandList, direct, tessellation, primitiveType);
            } else {
                super.executeBatch(commandList, batch, tessellation, primitiveType);
            }
        } finally {
            TerrainDrawStats.endExecuteZone();
        }
    }

    private static final class ReusableCachedBatch extends CachedBatch {
        private static final byte[] NO_SECTIONS = new byte[0];

        private MultiDrawBatch batch;
        private GlTessellation tessellation;

        ReusableCachedBatch() {
            super(null, null, NO_SECTIONS, 0, 0, 0, 0, 0, 0, 0);
        }

        CachedBatch wrap(MultiDrawBatch batch, GlTessellation tessellation) {
            this.batch = batch;
            this.tessellation = tessellation;
            return this;
        }

        @Override
        public MultiDrawBatch getBatch() {
            return this.batch;
        }

        @Override
        public GlTessellation getTessellation() {
            return this.tessellation;
        }
    }

    private void voxelizeShadowTerrain(ChunkRenderMatrices matrices, ChunkRenderListIterable renderLists, TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (GRAPHICS_STAGE_STORAGE_WRITES) return;
        if (!ShadowRenderingState.areShadowsCurrentlyBeingRendered()) return;
        if (!renderLists.hasPass(renderPass)) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_RENDER_LISTS);
            return;
        }

        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (!(pipeline instanceof DeferredWorldRenderingPipeline deferred)) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_DEFERRED_PIPELINE);
            return;
        }
        final ComputeProgram voxelCompute = deferred.getShadowVoxelizationCompute();
        if (voxelCompute == null) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_VOXELIZATION_COMPUTE);
            return;
        }

        final int prevProgram = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        voxelCompute.use();
        deferred.prepareShadowVoxelizationCompute(matrices.modelView());
        try {
            shadowVoxelizer.walkPass(renderLists, renderPass, renderPass.vertexType().getLayout().vertex(), camera, occlusionCamera, useBlockFaceCulling(), shadowVoxelSink);
            shadowVoxelSink.flush();
        } finally {
            shadowVoxelSink.discard();
            if (prevProgram != 0) GLSMPrograms.glUseProgram(prevProgram);
        }
    }

    @Override
    protected boolean useBlockFaceCulling() {
        return IrisShaderProviderHolder.shouldUseFaceCulling();
    }

    @Override
    protected void configureShaderInterface(ChunkShaderInterface shader) {
        if (irisProgram == null) {
            shader.setTextureSlot(ChunkShaderTextureSlot.BLOCK, 0);
            shader.setTextureSlot(ChunkShaderTextureSlot.LIGHT, 1);
        }
    }
}
