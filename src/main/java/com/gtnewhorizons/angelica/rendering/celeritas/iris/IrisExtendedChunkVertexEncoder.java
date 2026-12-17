package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.*;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType.STRIDE;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType.encodeMidTexture;

import net.coderbot.iris.vertices.ExtendedDataHelper;
import net.coderbot.iris.vertices.NormalHelper;
import net.coderbot.iris.vertices.NormI8;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.VanillaLikeChunkVertex;

public final class IrisExtendedChunkVertexEncoder extends IrisChunkVertexEncoderBase {
    private static final int MID_TEX_OFFSET = IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute("mc_midTexCoord").getPointer();
    private static final int TANGENT_OFFSET = IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute("at_tangent").getPointer();
    private static final int NORMAL_OFFSET = IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute("iris_Normal").getPointer();
    private static final int MC_ENTITY_OFFSET = IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute("mc_Entity").getPointer();
    private static final int MID_BLOCK_OFFSET = IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute("at_midBlock").getPointer();

    @Override
    public long writePrimitive(long ptr, Material material, Vertex[] vertices, int sectionIndex) {
        final BlockRenderContext ctx = context;
        final int mcEntity = ((ctx.blockId + 1) << 1) | (ctx.renderType & 1);

        float uSum = 0;
        float vSum = 0;
        long vertexPtr = ptr;
        for (Vertex vertex : vertices) {
            VanillaLikeChunkVertex.writeVertexWithoutRdhFactor(vertexPtr, material, vertex, sectionIndex);
            memPutInt(vertexPtr + MC_ENTITY_OFFSET, mcEntity);
            memPutInt(vertexPtr + MID_BLOCK_OFFSET, ExtendedDataHelper.computeMidBlock(vertex.x, vertex.y, vertex.z, ctx.localPosX, ctx.localPosY, ctx.localPosZ));
            memPutByte(vertexPtr + MID_BLOCK_OFFSET + 3, ctx.lightValue);
            uSum += vertex.u;
            vSum += vertex.v;
            vertexPtr += STRIDE;
        }

        final int midUV = encodeMidTexture(uSum * 0.25f, vSum * 0.25f);

        quad.vertices = vertices;
        NormalHelper.computeFaceNormal(normal, quad);
        final int packedNormal = NormI8.pack(normal);
        final int tangent = NormalHelper.computeTangent(normal.x, normal.y, normal.z, quad);

        for (long p = ptr; p < vertexPtr; p += STRIDE) {
            memPutInt(p + MID_TEX_OFFSET, midUV);
            memPutInt(p + NORMAL_OFFSET, packedNormal);
            memPutInt(p + TANGENT_OFFSET, tangent);
        }

        return vertexPtr;
    }
}
