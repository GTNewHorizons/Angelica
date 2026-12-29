package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.profiling.SlowDraws;
import com.gtnewhorizons.angelica.rendering.celeritas.BlockRenderLayer;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.block.Block;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public class IrisCeleritasShaderProvider implements IrisShaderProvider {
    private final IrisCeleritasChunkProgramOverrides overrides = new IrisCeleritasChunkProgramOverrides();
    private RenderPassConfiguration<?> renderPassConfiguration;

    @Override
    public boolean isShadersEnabled() {
        return Iris.getCurrentPack().isPresent();
    }

    @Override
    public boolean isShadowPass() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    public boolean shouldUseFaceCulling() {
        return !ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    @Nullable
    public GlProgram<ChunkShaderInterface> getShaderOverride(TerrainRenderPass pass) {
        if (!isShadersEnabled() || renderPassConfiguration == null) {
            return null;
        }
        return overrides.getProgramOverride(pass, renderPassConfiguration);
    }

    @Override
    public ChunkVertexType getVertexType(ChunkVertexType defaultType) {
        if (isShadersEnabled() && BlockRenderingSettings.INSTANCE.shouldUseExtendedVertexFormat()) {
            return TerrainVertexFormats.forShaders();
        }
        return defaultType;
    }

    @Override
    public void setRenderPassConfiguration(RenderPassConfiguration<?> configuration) {
        this.renderPassConfiguration = configuration;
    }

    @Override
    @Nullable
    public Map<Block, BlockRenderLayer> getBlockTypeIds() {
        return BlockRenderingSettings.INSTANCE.getBlockTypeIds();
    }

    public void deleteShaders() {
        overrides.deleteShaders();
    }

    public void prepareTerrainPrograms(CeleritasTerrainPipeline pipeline) {
        if (pipeline == null) {
            overrides.deleteShaders();
            return;
        }
        overrides.prepareShaders(pipeline);
    }

    // A separate overrides instance, so the terrain programs in use are left alone
    public List<SlowDraws.EarlyDraw> compileTerrainPrograms(CeleritasTerrainPipeline pipeline) {
        if (pipeline == null) return List.of();
        final IrisCeleritasChunkProgramOverrides scratch = new IrisCeleritasChunkProgramOverrides();
        try {
            scratch.createShaders(pipeline);
            return scratch.earlyDraws(pipeline, TerrainVertexFormats.forShaders());
        } finally {
            scratch.deleteShaders();
        }
    }

    public IrisCeleritasChunkProgramOverrides getOverrides() {
        return overrides;
    }
}
