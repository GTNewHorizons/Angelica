package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import org.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeFormat;
import org.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexLayout;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;

import java.util.Map;

public class IrisQuadRelativeChunkVertexType implements ChunkVertexType {
    public static final QuadRelativeChunkVertex BASE_TYPE = ChunkMeshFormats.QUAD_RELATIVE;

    public static final int BLOCK_OFFSET_SHIFT = 0;
    public static final int BLOCK_OFFSET_BITS = 2;
    public static final int LIGHT_SHIFT = BLOCK_OFFSET_SHIFT + 3 * BLOCK_OFFSET_BITS;
    public static final int LIGHT_BITS = 4;
    public static final int RENDER_TYPE_SHIFT = LIGHT_SHIFT + LIGHT_BITS;
    public static final int RENDER_TYPE_BITS = 1;
    public static final int BLOCK_ID_SHIFT = RENDER_TYPE_SHIFT + RENDER_TYPE_BITS;
    public static final int BLOCK_ID_BITS = 16;

    public static final int HEADER_STRIDE = QuadRelativeChunkVertex.HEADER_STRIDE + 12;

    public static final GlVertexFormat HEADER_FORMAT = GlVertexFormat.builder(HEADER_STRIDE)
        .addElements(QuadRelativeChunkVertex.HEADER_FORMAT.getAttributes())
        .addElement("iris_Normal", QuadRelativeChunkVertex.HEADER_STRIDE, GlVertexAttributeFormat.BYTE, 3, true, false)
        .addElement("at_tangent", QuadRelativeChunkVertex.HEADER_STRIDE + 4, GlVertexAttributeFormat.BYTE, 4, true, false)
        .addElement("mc_midTexCoord", QuadRelativeChunkVertex.HEADER_STRIDE + 8, GlVertexAttributeFormat.UNSIGNED_SHORT, 2, true, false)
        .build();

    public static final ChunkVertexLayout LAYOUT = ChunkVertexLayout.withHeader(QuadRelativeChunkVertex.VERTEX_FORMAT, HEADER_FORMAT, 4);

    @Override
    public ChunkVertexLayout getLayout() {
        return LAYOUT;
    }

    @Override
    public String getShaderLibrary() {
        return "angelica:include/vertex_format/iris_quad_relative.glsl";
    }

    @Override
    public Map<String, String> getDefines() {
        final Map<String, String> defines = ChunkVertexType.super.getDefines();
        defines.put("IRIS_EXTENSION_SHIFT", QuadRelativeChunkVertex.EXTENSION_SHIFT + "u");
        defines.put("IRIS_BLOCK_OFFSET_SHIFT", BLOCK_OFFSET_SHIFT + "u");
        defines.put("IRIS_BLOCK_OFFSET_BITS", BLOCK_OFFSET_BITS + "u");
        defines.put("IRIS_LIGHT_SHIFT", LIGHT_SHIFT + "u");
        defines.put("IRIS_LIGHT_BITS", LIGHT_BITS + "u");
        defines.put("IRIS_RENDER_TYPE_SHIFT", RENDER_TYPE_SHIFT + "u");
        defines.put("IRIS_RENDER_TYPE_BITS", RENDER_TYPE_BITS + "u");
        defines.put("IRIS_BLOCK_ID_SHIFT", BLOCK_ID_SHIFT + "u");
        defines.put("IRIS_BLOCK_ID_BITS", BLOCK_ID_BITS + "u");
        return defines;
    }

    @Override
    public ChunkVertexEncoder createEncoder() {
        return new IrisQuadRelativeChunkVertexEncoder();
    }
}
