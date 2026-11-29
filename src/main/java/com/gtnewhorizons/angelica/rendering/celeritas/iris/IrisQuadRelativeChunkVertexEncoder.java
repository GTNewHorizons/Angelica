package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.BASE_TYPE;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.BLOCK_ID_BITS;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.BLOCK_ID_SHIFT;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_SHIFT;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.HEADER_FORMAT;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.HEADER_STRIDE;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.LIGHT_BITS;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.LIGHT_SHIFT;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.RENDER_TYPE_BITS;
import static com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType.RENDER_TYPE_SHIFT;

import net.coderbot.iris.vertices.NormI8;
import net.coderbot.iris.vertices.NormalHelper;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;

public final class IrisQuadRelativeChunkVertexEncoder extends IrisChunkVertexEncoderBase {
    private static final int BLOCK_OFFSET_MAX = (1 << BLOCK_OFFSET_BITS) - 1;
    private static final int LIGHT_MAX = (1 << LIGHT_BITS) - 1;
    private static final int RENDER_TYPE_MASK = (1 << RENDER_TYPE_BITS) - 1;
    private static final int BLOCK_ID_MASK = (1 << BLOCK_ID_BITS) - 1;

    private static final int NORMAL_OFFSET = HEADER_FORMAT.getAttribute("iris_Normal").getPointer();
    private static final int TANGENT_OFFSET = HEADER_FORMAT.getAttribute("at_tangent").getPointer();
    private static final int MID_TEX_OFFSET = HEADER_FORMAT.getAttribute("mc_midTexCoord").getPointer();

    private static final float MID_TEX_MAX = 0xFFFF;

    private final QuadRelativeChunkVertex.Encoder baseEncoder = BASE_TYPE.createEncoder();

    @Override
    public long writePrimitive(long ptr, Material material, Vertex[] vertices, int sectionIndex) {
        final BlockRenderContext ctx = context;
        final QuadRelativeChunkVertex.Encoder base = baseEncoder;
        base.prepare(vertices);

        final int extension = (encodeBlockOffset(base.originBlock(0), ctx.localPosX) << BLOCK_OFFSET_SHIFT)
            | (encodeBlockOffset(base.originBlock(1), ctx.localPosY) << (BLOCK_OFFSET_SHIFT + BLOCK_OFFSET_BITS))
            | (encodeBlockOffset(base.originBlock(2), ctx.localPosZ) << (BLOCK_OFFSET_SHIFT + 2 * BLOCK_OFFSET_BITS))
            | (Math.min(ctx.lightValue & 0xFF, LIGHT_MAX) << LIGHT_SHIFT)
            | ((ctx.renderType & RENDER_TYPE_MASK) << RENDER_TYPE_SHIFT)
            | ((ctx.blockId & BLOCK_ID_MASK) << BLOCK_ID_SHIFT);

        final long end = base.writeQuad(ptr, material, vertices, sectionIndex, extension, HEADER_STRIDE);

        quad.vertices = vertices;
        NormalHelper.computeFaceNormal(normal, quad);
        memPutInt(ptr + NORMAL_OFFSET, NormI8.pack(normal));
        memPutInt(ptr + TANGENT_OFFSET, NormalHelper.computeTangent(normal.x, normal.y, normal.z, quad));

        float uSum = 0;
        float vSum = 0;
        for (Vertex vertex : vertices) {
            uSum += vertex.u;
            vSum += vertex.v;
        }
        memPutInt(ptr + MID_TEX_OFFSET, encodeMidTexCoord(uSum * 0.25f) | (encodeMidTexCoord(vSum * 0.25f) << 16));

        return end;
    }

    private static int encodeBlockOffset(int originBlock, int localPos) {
        return Math.max(0, Math.min(BLOCK_OFFSET_MAX, originBlock - (localPos & 15) + 1));
    }

    private static int encodeMidTexCoord(float value) {
        return Math.round(Math.max(0f, Math.min(1f, value)) * MID_TEX_MAX);
    }
}
