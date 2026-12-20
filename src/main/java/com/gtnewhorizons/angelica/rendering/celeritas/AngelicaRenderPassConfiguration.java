package com.gtnewhorizons.angelica.rendering.celeritas;

import com.google.common.collect.ImmutableListMultimap;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.utils.SpritePadding;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import lombok.Getter;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import me.jellysquid.mods.sodium.client.gui.options.named.MipmapGeneration;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.lwjgl.opengl.GL11;

import java.util.LinkedHashMap;
import java.util.Map;

public class AngelicaRenderPassConfiguration {

    public static TerrainRenderPass SOLID_PASS, CUTOUT_MIPPED_PASS, TRANSLUCENT_PASS;
    public static Material SOLID_MATERIAL, CUTOUT_MIPPED_MATERIAL, CUTOUT_MATERIAL, TRANSLUCENT_MATERIAL;

    @Getter
    private static boolean rgssEnabled;

    private static TerrainRenderPass.TerrainRenderPassBuilder builderForRenderType(int pass, boolean disableAlphaTest,
        AlphaCutoffParameter alphaCutoff, ChunkVertexType vertexType) {
        final TerrainRenderPass.TerrainRenderPassBuilder builder = TerrainRenderPass.builder()
            .pipelineState(new AngelicaPipelineState(pass, disableAlphaTest, alphaCutoff))
            .fragmentDiscard(!disableAlphaTest && alphaCutoff != AlphaCutoffParameter.ZERO)
            .vertexType(vertexType)
            .chunkFadeInDurationMs(ClientProxy.options().quality.chunkFadeInDuration)
            .primitiveType(QuadPrimitiveType.TRIANGULATED);

        samplerDefines(rgssEnabled, SodiumGameOptions.usesTerrainTexelSnap(),
            SodiumGameOptions.effectiveTextureFilterMode().usesAnisotropy(), SodiumGameOptions.terrainMipmapLevels())
            .forEach(builder::extraDefine);

        return builder;
    }

    /** Defines selecting the terrain fragment shader's sampling path. */
    public static Map<String, String> samplerDefines(boolean rgss, boolean texelSnap, boolean anisotropic, int mipmapLevels) {
        final Map<String, String> defines = new LinkedHashMap<>();
        if (rgss) {
            defines.put("USE_RGSS", "");
        }
        if (texelSnap) {
            defines.put("USE_TEXEL_SNAP", "");
        }
        if (anisotropic) {
            defines.put("USE_ANISOTROPIC", "");
            defines.put("TERRAIN_GUTTER", SpritePadding.gutterFor(mipmapLevels, true) + ".0");
        }
        if (mipmapLevels <= 0) {
            defines.put("TERRAIN_NO_MIPS", "");
        }
        return defines;
    }

    public static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType) {
        rgssEnabled = SodiumGameOptions.effectiveTextureFilterMode().usesRgss();
        final AlphaCutoffParameter translucentCutoff = MipmapGeneration.alphaFloorCutoff();

        SOLID_PASS = builderForRenderType(0, true, AlphaCutoffParameter.HALF, vertexType)
            .name("solid")
            .useReverseOrder(false)
            .build();

        CUTOUT_MIPPED_PASS = builderForRenderType(0, false, AlphaCutoffParameter.HALF, vertexType)
            .name("cutout_mipped")
            .useReverseOrder(false)
            .build();

        TRANSLUCENT_PASS = builderForRenderType(1, false, translucentCutoff, vertexType)
            .name("translucent")
            .useReverseOrder(true)
            .useTranslucencySorting(ClientProxy.options().performance.translucencyMode.sorts())
            .extraDefine("TRANSLUCENCY_SPLIT", "")
            .build();

        TRANSLUCENT_MATERIAL = new Material(TRANSLUCENT_PASS, translucentCutoff, true);
        SOLID_MATERIAL = new Material(SOLID_PASS, AlphaCutoffParameter.ZERO, true);
        CUTOUT_MIPPED_MATERIAL = new Material(CUTOUT_MIPPED_PASS, AlphaCutoffParameter.HALF, true);
        CUTOUT_MATERIAL = new Material(CUTOUT_MIPPED_PASS, AlphaCutoffParameter.ONE_TENTH, false);

        final ImmutableListMultimap.Builder<BlockRenderLayer, TerrainRenderPass> vanillaRenderStages = ImmutableListMultimap.builder();
        vanillaRenderStages.put(BlockRenderLayer.SOLID, SOLID_PASS);
        vanillaRenderStages.put(BlockRenderLayer.CUTOUT, CUTOUT_MIPPED_PASS);
        vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, CUTOUT_MIPPED_PASS);
        vanillaRenderStages.put(BlockRenderLayer.TRANSLUCENT, TRANSLUCENT_PASS);

        // Material lookup by terrain layer
        final Map<BlockRenderLayer, Material> renderTypeToMaterialMap = new Reference2ReferenceOpenHashMap<>(4, Reference2ReferenceOpenHashMap.VERY_FAST_LOAD_FACTOR);
        renderTypeToMaterialMap.put(BlockRenderLayer.SOLID, SOLID_MATERIAL);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT, CUTOUT_MATERIAL);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT_MIPPED, CUTOUT_MIPPED_MATERIAL);
        renderTypeToMaterialMap.put(BlockRenderLayer.TRANSLUCENT, TRANSLUCENT_MATERIAL);

        return new RenderPassConfiguration<>(renderTypeToMaterialMap, vanillaRenderStages.build().asMap(), CUTOUT_MIPPED_MATERIAL, CUTOUT_MIPPED_MATERIAL, TRANSLUCENT_MATERIAL, TerrainSampling.NATIVE);
    }

    private static final class AngelicaPipelineState implements TerrainRenderPass.PipelineState {
        private final int pass;
        private final boolean disableAlphaTest;
        private final float alphaCutoff;
        private int alphaStateDepth = -1;

        private AngelicaPipelineState(int pass, boolean disableAlphaTest, AlphaCutoffParameter alphaCutoff) {
            this.pass = pass;
            this.disableAlphaTest = disableAlphaTest;
            this.alphaCutoff = alphaCutoff.cutoff();
        }

        @Override
        public void setup() {
            GLSMDepthStencilAlpha.glDepthMask(true);

            if (alphaCutoff > 0.0f) {
                if (alphaStateDepth >= 0) {
                    GLSMAttribStack.popStateTo(alphaStateDepth);
                    alphaStateDepth = -1;
                }
                alphaStateDepth = GLSMAttribStack.pushState(StateSet.ALPHA);
                GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, alphaCutoff);
                if (pass == 1) {
                    GLSMDepthStencilAlpha.enableAlphaTest();
                }
            }
            if (disableAlphaTest) {
                GLSMDepthStencilAlpha.disableAlphaTest();
            }
        }

        @Override
        public void clear() {
            if (alphaStateDepth >= 0) {
                GLSMAttribStack.popStateTo(alphaStateDepth);
                alphaStateDepth = -1;
            }
            if (disableAlphaTest) {
                GLSMDepthStencilAlpha.enableAlphaTest();
            }
        }
    }
}
