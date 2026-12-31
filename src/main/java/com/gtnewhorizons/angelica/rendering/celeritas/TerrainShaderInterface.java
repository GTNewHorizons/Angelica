package com.gtnewhorizons.angelica.rendering.celeritas;

import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import org.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import org.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;

final class TerrainShaderInterface extends DefaultChunkShaderInterface {
    // The base class throws on any primitive type but celeritas' own.
    private static final TerrainRenderPass TRIANGLES = TerrainRenderPass.builder()
        .name("triangles")
        .pipelineState(TerrainRenderPass.PipelineState.DEFAULT)
        .vertexType(ChunkMeshFormats.VANILLA_LIKE)
        .primitiveType(QuadPrimitiveType.TRIANGULATED)
        .build();

    Runnable extensionUniforms;

    TerrainShaderInterface(ShaderBindingContext context, ChunkShaderOptions options, ChunkShaderEnvironment environment) {
        super(context, options, environment);
    }

    @Override
    public void setupState(TerrainRenderPass pass) {
        super.setupState(pass.primitiveType() == FirstVertexQuads.INSTANCE ? TRIANGLES : pass);
        if (extensionUniforms != null) extensionUniforms.run();
    }
}
