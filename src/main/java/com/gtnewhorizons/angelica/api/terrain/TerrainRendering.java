package com.gtnewhorizons.angelica.api.terrain;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.api.shaders.ShaderPacks;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.BlockMaterialAttribute;
import com.gtnewhorizons.angelica.rendering.StateAwareTessellator;
import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaRenderSectionManager;
import com.gtnewhorizons.angelica.rendering.celeritas.BlockRenderLayer;
import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;
import com.gtnewhorizons.angelica.utils.AnimationsRenderUtils;
import com.prupe.mcpatcher.mal.block.RenderBlocksUtils;
import me.jellysquid.mods.sodium.client.gui.options.named.MipmapGeneration;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.block_rendering.NbtConditionalIdMap;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockStaticLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;

import java.util.Map;

/**
 * For mods that bake block geometry outside the chunk renderer and want it to match terrain, including under a
 * shaderpack (terrain programs, block.properties materials, the pack's AO and directional shading).
 * <p>
 * Render thread only, bakes included. Begin/end pairs nest, call the end in a finally block. An end without a begin
 * throws. Rebake when {@link #getTerrainReloadCount} changes.
 */
public final class TerrainRendering {

    private static int terrainDrawDepth;
    // Whether the outermost terrain draw pushed an override phase
    private static boolean terrainDrawPushed;
    private static int ownAttributesDepth;
    private static int terrainReloadCount;
    private static boolean fullPrecision;
    private static TerrainRegionFilter regionFilter;

    @FunctionalInterface
    public interface SectionVisitor {
        void visit(int sectionX, int sectionY, int sectionZ);
    }

    private TerrainRendering() {}

    /** Set before reloading terrain. Only affects the built-in terrain format without shader packs. */
    public static boolean setFullPrecision(boolean enabled) {
        requireRenderThread();
        final boolean previous = fullPrecision;
        fullPrecision = enabled;
        return previous;
    }

    public static boolean isFullPrecision() {
        return fullPrecision;
    }

    private static AngelicaRenderSectionManager sections() {
        final var renderer = CeleritasWorldRenderer.getInstanceOrNull();
        return renderer == null ? null : renderer.getRenderSectionManager();
    }

    /** Increments on section changes. Returns -1 outside a world. */
    public static long getSectionRevision() {
        requireRenderThread();
        final var manager = sections();
        return manager == null ? -1 : manager.getSectionRevision();
    }

    /** Includes off-screen sections. Do not reload terrain during traversal. */
    public static void forEachSection(SectionVisitor action) {
        requireRenderThread();
        final var manager = sections();
        if (manager == null) return;
        for (RenderSection section : manager.getAllRenderSections()) {
            action.visit(section.getChunkX(), section.getChunkY(), section.getChunkZ());
        }
    }

    /** Coordinates are in sections, not blocks. */
    public static void rebuildSection(int sectionX, int sectionY, int sectionZ, boolean important) {
        requireRenderThread();
        final var manager = sections();
        if (manager != null) manager.scheduleRebuild(sectionX, sectionY, sectionZ, important);
    }

    /**
     * Uses the pack's terrain program until {@link #endTerrainDraw} instead of the current phase's. The outermost call
     * picks the program. No-op without a shaderpack.
     *
     * @param translucent true for render pass 1, false for solid and cutout
     */
    public static void beginTerrainDraw(boolean translucent) {
        requireRenderThread();
        if (terrainDrawDepth++ > 0) return;
        terrainDrawPushed = ShaderPacks.isInUse();
        if (terrainDrawPushed) {
            GbufferPrograms.pushOverridePhase(translucent ? WorldRenderingPhase.TERRAIN_TRANSLUCENT : WorldRenderingPhase.TERRAIN_CUTOUT);
        }
    }

    public static void endTerrainDraw() {
        requireRenderThread();
        if (terrainDrawDepth == 0) throw new IllegalStateException("endTerrainDraw without beginTerrainDraw");
        if (--terrainDrawDepth > 0) return;
        if (terrainDrawPushed) GbufferPrograms.popOverridePhase();
        terrainDrawPushed = false;
    }

    /**
     * Goes up each time terrain is rebuilt from scratch, such as after a pack, smooth lighting or mipmap change, or a
     * world or dimension change
     */
    public static int getTerrainReloadCount() {
        return terrainReloadCount;
    }

    /** Pass null to draw all visible regions. */
    public static TerrainRegionFilter setRegionFilter(TerrainRegionFilter filter) {
        requireRenderThread();
        final TerrainRegionFilter previous = regionFilter;
        regionFilter = filter;
        return previous;
    }

    public static TerrainRegionFilter getRegionFilter() {
        return regionFilter;
    }

    /** Called by the world renderer when it reloads terrain */
    public static void onTerrainReload() {
        terrainReloadCount++;
    }

    /** Called after a crash recovery. Drops scopes a draw left open when it threw. */
    public static void resetAfterCrash() {
        TerrainView.set(TerrainView.DEFAULT);
        terrainDrawDepth = 0;
        terrainDrawPushed = false;
        ownAttributesDepth = 0;
    }

    /** True when the pack wants AO in vertex colour alpha instead of multiplied into the colour */
    public static boolean usesSeparateAo() {
        return ShaderPacks.isInUse() && BlockRenderingSettings.INSTANCE.shouldUseSeparateAo();
    }

    /**
     * True when the chunk mesher relights terrain with the pipeline {@link TerrainLighter} uses. Only faces marked by
     * {@link #isSmoothLit} (and fluids under a pack) are relit, the rest keep their baked light.
     */
    public static boolean usesTerrainLighting() {
        return ShaderPacks.isInUse() || BlockRenderingSettings.INSTANCE.shouldUseSeparateAo()
            || ClientProxy.options().quality.useCeleritasSmoothLighting;
    }

    /**
     * Alpha cutoff terrain uses for a render pass without a shaderpack. Pass 0 is 0.5 (vanilla uses 0.1), pass 1
     * follows the mipmap setting.
     */
    public static float getAlphaCutoff(int pass) {
        return pass == 0 ? AlphaCutoffParameter.HALF.cutoff() : MipmapGeneration.alphaFloorCutoff().cutoff();
    }

    /** True when the pack does its own directional shading, so terrain is baked without vanilla's face shading */
    public static boolean disablesDirectionalShading() {
        return ShaderPacks.isInUse() && BlockRenderingSettings.INSTANCE.shouldDisableDirectionalShading();
    }

    /**
     * Forge render pass the pack moves this block to (e.g. {@code layer.translucent}), -1 if not moved or no pack. The
     * mesher only draws a moved block in that pass.
     */
    public static int getRenderPassOverride(Block block) {
        if (!ShaderPacks.isInUse()) return -1;
        final Map<Block, BlockRenderLayer> overrides = BlockRenderingSettings.INSTANCE.getBlockTypeIds();
        if (overrides == null) return -1;
        final BlockRenderLayer layer = overrides.get(block);
        return layer == null ? -1 : layer.toVanillaPass();
    }

    /** The pack's block.properties id, -1 if unmapped or no pack */
    public static int getBlockMaterialId(Block block, int metadata) {
        return ShaderPacks.isInUse() ? BlockMaterialAttribute.blockMaterialId(block, metadata) : -1;
    }

    /**
     * The block.properties id the mesher gives this block at this position. Unlike the plain lookup it applies the
     * pack's tile entity NBT conditions, falls back to a fluid's still or flowing twin, applies snowy entries and
     * resolves double plant tops. A renderer can still override it per quad, see {@link #getQuadMaterialId}. -1 if
     * unmapped or no pack.
     */
    public static int getBlockMaterialId(IBlockAccess world, Block block, int metadata, int x, int y, int z) {
        requireRenderThread();
        if (!ShaderPacks.isInUse()) return -1;
        if (isFluid(block)) {
            int id = BlockMaterialAttribute.blockMaterialId(block, metadata);
            if (id == -1) {
                Block twin = null;
                if (block instanceof BlockStaticLiquid) twin = Block.getBlockById(Block.getIdFromBlock(block) - 1);
                else if (block instanceof BlockDynamicLiquid) twin = Block.getBlockById(Block.getIdFromBlock(block) + 1);
                if (twin != null) id = BlockMaterialAttribute.blockMaterialId(twin, metadata);
            }
            return id;
        }
        final int nbtId = nbtConditionalId(world, block, metadata, x, y, z);
        if (nbtId != -1) return nbtId;
        int effectiveMeta = metadata;
        if (BlockRenderingSettings.INSTANCE.hasSnowyEntries()
            && BlockRenderingSettings.INSTANCE.getSnowyBlocks().contains(block)
            && RenderBlocksUtils.isSnowCovered(world, x, y, z)) {
            effectiveMeta |= BlockMaterialMapping.SNOWY_META_BIT;
        } else if (block instanceof BlockDoublePlant doublePlant && BlockDoublePlant.func_149887_c(metadata)) {
            effectiveMeta = 0x8 | (doublePlant.func_149885_e(world, x, y, z) & 7);
        }
        return BlockMaterialAttribute.blockMaterialId(block, effectiveMeta);
    }

    // The mesher's tile entity NBT lookup. Its per position cache is keyed to the real world and invalidated by tile
    // entity updates there, so other block accesses skip it
    private static int nbtConditionalId(IBlockAccess world, Block block, int metadata, int x, int y, int z) {
        final NbtConditionalIdMap<Block> map = BlockRenderingSettings.INSTANCE.getBlockNbtMap();
        if (map == null || !map.hasConditions(block)) return -1;
        final World realWorld = Minecraft.getMinecraft().theWorld;
        if (realWorld == null || world != realWorld) return resolveNbtId(map, world, block, metadata, x, y, z);
        final long packedPos = BlockRenderingSettings.packBlockPos(x, y, z);
        final long tick = realWorld.getTotalWorldTime();
        int id = BlockRenderingSettings.getCachedTeNbtId(packedPos, tick);
        if (id == BlockRenderingSettings.CACHE_MISS) {
            id = resolveNbtId(map, world, block, metadata, x, y, z);
            BlockRenderingSettings.cacheTeNbtId(packedPos, id, tick);
        }
        return id;
    }

    private static int resolveNbtId(NbtConditionalIdMap<Block> map, IBlockAccess world, Block block, int metadata,
        int x, int y, int z) {
        final TileEntity te = world.getTileEntity(x, y, z);
        if (te == null) return -1;
        final NBTTagCompound nbt = new NBTTagCompound();
        te.writeToNBT(nbt);
        return map.resolve(block, nbt, metadata);
    }

    /**
     * The material id for the quad starting at this vertex, given the block's id from {@link #getBlockMaterialId}.
     * Renderers can override it per quad while {@link #setMeshing} is on, like they can for the mesher. A GTNHLib
     * {@code DirectTessellator} keeps no record of it and throws, use {@link #getMaterialId} as each vertex is added.
     */
    public static int getQuadMaterialId(Tessellator tessellator, int firstVertex, int blockMaterialId) {
        if (tessellator instanceof DirectTessellator) {
            throw new IllegalArgumentException("A DirectTessellator records no material ids, use getMaterialId as vertices are added");
        }
        final StateAwareTessellator state = (StateAwareTessellator) tessellator;
        // Only recorded while meshing, and kept until the tessellator resets
        if (firstVertex < 0 || firstVertex >= state.angelica$getRecordedVertexCount()) return blockMaterialId;
        final int override = state.angelica$getShaderOverrideBlockIds()[firstVertex];
        if (override == StateAwareTessellator.UNMAPPED_SHADER_BLOCK_ID) return -1;
        return override != -1 ? override : blockMaterialId;
    }

    /**
     * The material id for the vertices being added, given the block's id from {@link #getBlockMaterialId}. The same
     * answer as {@link #getQuadMaterialId}, for a tessellator that looks at each vertex as it comes in.
     */
    public static int getMaterialId(Tessellator tessellator, int blockMaterialId) {
        final int override = ((StateAwareTessellator) tessellator).angelica$getShaderOverrideBlockId();
        if (override == StateAwareTessellator.UNMAPPED_SHADER_BLOCK_ID) return -1;
        return override != -1 ? override : blockMaterialId;
    }

    /** Water or lava material, what the mesher treats as a fluid for lighting and material ids */
    public static boolean isFluid(Block block) {
        final Material material = block.getMaterial();
        return material == Material.water || material == Material.lava;
    }

    /**
     * Makes RenderBlocks draw like it does for the chunk mesher. Blocks that would take vanilla's smooth lighting path
     * are drawn flat and marked (see {@link #isSmoothLit}) so they can be relit with {@link TerrainLighter}. Only
     * applies when {@link #usesTerrainLighting} would. Turn it off in a finally block.
     *
     * @param tessellator the one RenderBlocks draws into, {@code TessellatorManager.get()} (inside a GTNHLib capture
     *                    that's the capturing one, not {@code Tessellator.instance}). Turning meshing on for any other
     *                    throws.
     */
    public static void setMeshing(Tessellator tessellator, boolean meshing) {
        requireRenderThread();
        // Off is allowed on any, the finally that turns it off can run after the capture ended
        if (meshing && tessellator != TessellatorManager.get()) {
            throw new IllegalArgumentException("setMeshing needs TessellatorManager.get(), RenderBlocks doesn't draw into "
                + tessellator);
        }
        ((StateAwareTessellator) tessellator).angelica$setCeleritasMeshing(meshing);
    }

    /** True while the vertices being added are from a face the mesher would relight (see {@link #setMeshing}) */
    public static boolean isSmoothLit(Tessellator tessellator) {
        return ((StateAwareTessellator) tessellator).angelica$isAppliedAo();
    }

    /** True while the vertices being added should get no directional shading */
    public static boolean hasNoDirectionalShading(Tessellator tessellator) {
        return ((StateAwareTessellator) tessellator).angelica$isNoDirectionalShading();
    }

    /**
     * Attribute location of mc_Entity. Two shorts per vertex, the material id and 0 (1 for fluids). Only bind it while a
     * shaderpack is in use.
     */
    public static int getMaterialAttributeLocation() {
        return ProgramCreator.MC_ENTITY;
    }

    /**
     * Attribute location of mc_midTexCoord, the centre of the vertex's sprite. Two floats per vertex. Only bind it while
     * a shaderpack is in use, between {@link #beginOwnExtendedAttributes} and {@link #endOwnExtendedAttributes}.
     */
    public static int getMidTexCoordAttributeLocation() {
        return ProgramCreator.MC_MID_TEX_COORD;
    }

    /** Attribute location of at_tangent, four floats per vertex (w is handedness). Same rules as mc_midTexCoord. */
    public static int getTangentAttributeLocation() {
        return ProgramCreator.AT_TANGENT;
    }

    /**
     * Stops Angelica generating mc_midTexCoord and at_tangent for draws until {@link #endOwnExtendedAttributes}, for
     * draws that supply their own.
     */
    public static void beginOwnExtendedAttributes() {
        requireRenderThread();
        ownAttributesDepth++;
        FfpExtendedAttribs.beginInternalDraw();
    }

    public static void endOwnExtendedAttributes() {
        requireRenderThread();
        if (ownAttributesDepth == 0) {
            throw new IllegalStateException("endOwnExtendedAttributes without beginOwnExtendedAttributes");
        }
        ownAttributesDepth--;
        FfpExtendedAttribs.endInternalDraw();
    }

    /**
     * Records the sprites used until closed. Angelica only animates sprites drawn this frame, so call
     * {@link SpriteCapture#markUsed} each frame the baked geometry is drawn.
     */
    public static SpriteCapture captureSprites() {
        requireRenderThread();
        return new SpriteCapture(AnimationsRenderUtils.captureSprites());
    }

    /** See {@link #captureSprites} */
    public static final class SpriteCapture implements AutoCloseable {

        private final AnimationsRenderUtils.SpriteCapture capture;

        private SpriteCapture(AnimationsRenderUtils.SpriteCapture capture) {
            this.capture = capture;
        }

        /** Marks the recorded sprites as drawn this frame. Only after {@link #close}. */
        public void markUsed() {
            capture.markUsed();
        }

        /** Stops recording, keeping what was recorded */
        @Override
        public void close() {
            capture.close();
        }
    }

    /** Reruns the visibility search. Meshes are kept. */
    public static void refreshVisibility() {
        requireRenderThread();
        invalidateVisibility();
    }

    static void invalidateVisibility() {
        final var manager = sections();
        if (manager != null) manager.markGraphDirty();
    }

    static void requireRenderThread() {
        if (!TessellatorManager.isOnMainThread()) {
            throw new IllegalStateException("Angelica's terrain API is render thread only");
        }
    }

    public static boolean isEntityVisible(Entity entity) {
        final var renderer = CeleritasWorldRenderer.getInstanceOrNull();
        return renderer == null || renderer.isEntityVisible(entity);
    }
}
