package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.vertices.ExtendedDataHelper;
import net.coderbot.iris.vertices.IrisQuadView;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockStaticLiquid;
import org.joml.Vector3f;

abstract class IrisChunkVertexEncoderBase implements ContextAwareChunkVertexEncoder {
    private final Reference2ObjectMap<Block, Int2IntMap> blockMetaMatches = BlockRenderingSettings.INSTANCE.getBlockMetaMatches();

    protected final VertexQuadView quad = new VertexQuadView();
    protected final Vector3f normal = new Vector3f();

    protected BlockRenderContext context;

    @Override
    public final void setContext(BlockRenderContext ctx) {
        this.context = ctx;
    }

    @Override
    public final void prepareToRenderBlock(BlockRenderContext ctx, Block block, int metadata, short renderType, byte lightValue) {
        this.context = ctx;
        ctx.blockId = (short) lookup(block, metadata);
        ctx.renderType = renderType;
        ctx.lightValue = lightValue;
    }

    @Override
    public final void prepareToRenderFluid(BlockRenderContext ctx, Block block, int metadata, byte lightValue) {
        this.context = ctx;
        ctx.blockId = fluidId(block, metadata);
        ctx.renderType = ExtendedDataHelper.FLUID_RENDER_TYPE;
        ctx.lightValue = lightValue;
    }

    @Override
    public final void finishRenderingBlock() {
        if (context != null) {
            context.reset();
        }
    }

    /**
     * Try and prevent material flickering
     */
    private short fluidId(Block block, int metadata) {
        int id = lookup(block, metadata);
        if (id == -1) {
            final Block counterpart = liquidCounterpart(block);
            if (counterpart != null) id = lookup(counterpart, metadata);
        }
        return (short) id;
    }

    private int lookup(Block block, int metadata) {
        final Int2IntMap metaMap = blockMetaMatches != null ? blockMetaMatches.get(block) : null;
        return metaMap != null ? BlockMaterialMapping.resolveId(metaMap, metadata) : -1;
    }

    private static Block liquidCounterpart(Block block) {
        if (block instanceof BlockStaticLiquid) return Block.getBlockById(Block.getIdFromBlock(block) - 1);
        if (block instanceof BlockDynamicLiquid) return Block.getBlockById(Block.getIdFromBlock(block) + 1);
        return null;
    }

    protected static final class VertexQuadView implements IrisQuadView {
        Vertex[] vertices;

        @Override public float x(int index) { return vertices[index].x; }
        @Override public float y(int index) { return vertices[index].y; }
        @Override public float z(int index) { return vertices[index].z; }
        @Override public float u(int index) { return vertices[index].u; }
        @Override public float v(int index) { return vertices[index].v; }
    }
}
