package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import org.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeFormat;
import org.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexLayout;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.VanillaLikeChunkVertex;

import java.util.stream.Collectors;

public class IrisExtendedChunkVertexType implements ChunkVertexType {
    public static final int STRIDE = 48;

    public static final GlVertexFormat VERTEX_FORMAT = GlVertexFormat.builder(STRIDE)
        .addElements(VanillaLikeChunkVertex.VERTEX_FORMAT.getAttributes().stream()
            .filter(a -> !a.getName().equals("a_RdhFactor")).collect(Collectors.toList()))
        .addElement("mc_midTexCoord", GlVertexFormat.NEXT_ALIGNED_POINTER, GlVertexAttributeFormat.UNSIGNED_SHORT, 2, false, false)
        .addElement("at_tangent", GlVertexFormat.NEXT_ALIGNED_POINTER, GlVertexAttributeFormat.BYTE, 4, true, false)
        .addElement("iris_Normal", GlVertexFormat.NEXT_ALIGNED_POINTER, GlVertexAttributeFormat.BYTE, 3, true, false)
        .addElement("mc_Entity", GlVertexFormat.NEXT_ALIGNED_POINTER, GlVertexAttributeFormat.UNSIGNED_INT, 1, false, true)
        .addElement("at_midBlock", GlVertexFormat.NEXT_ALIGNED_POINTER, GlVertexAttributeFormat.BYTE, 4, false, false)
        .build();

    public static final ChunkVertexLayout LAYOUT = ChunkVertexLayout.of(VERTEX_FORMAT);

    private static final int TEXTURE_MAX_VALUE = 32768;
    public static final float MID_TEX_SCALE = 1.0f / TEXTURE_MAX_VALUE;

    /** Pack UV as two unsigned shorts: low=u, high=v. */
    public static int encodeMidTexture(float u, float v) {
        return ((Math.round(u * TEXTURE_MAX_VALUE) & 0xFFFF)) |
               ((Math.round(v * TEXTURE_MAX_VALUE) & 0xFFFF) << 16);
    }

    @Override
    public ChunkVertexLayout getLayout() {
        return LAYOUT;
    }

    @Override
    public String getShaderLibrary() {
        return ChunkMeshFormats.VANILLA_LIKE.getShaderLibrary();
    }

    @Override
    public ChunkVertexEncoder createEncoder() {
        return new IrisExtendedChunkVertexEncoder();
    }
}
