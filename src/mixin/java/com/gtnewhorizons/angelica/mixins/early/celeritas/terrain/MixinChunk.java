package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook;
import com.gtnewhorizon.gtnhlib.api.blockstate.PaletteQueries;
import com.gtnewhorizon.gtnhlib.hash.Fnv1a64;
import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.compat.endlessids.EndlessIDsCompat;
import com.gtnewhorizons.angelica.event.ChunkBiomeDataChangedEvent;
import com.gtnewhorizons.angelica.mixins.interfaces.IChunkTileEntityMapHolder;
import com.gtnewhorizons.angelica.rendering.RenderThreadContext;
import com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice;
import com.gtnewhorizons.angelica.utils.AwaitingDescriptor;
import com.gtnewhorizons.angelica.utils.ConcurrentTileEntityMap;

@Mixin(Chunk.class)
public abstract class MixinChunk implements IChunkTileEntityMapHolder {

    @Shadow public Map<ChunkPosition, TileEntity> chunkTileEntityMap;
    @Shadow public World worldObj;
    @Shadow private ExtendedBlockStorage[] storageArrays;
    @Final @Shadow public int xPosition;
    @Final @Shadow public int zPosition;

    @Shadow public abstract void addTileEntity(TileEntity te);

    @Shadow public abstract BiomeGenBase getBiomeGenForWorldCoords(int x, int z, WorldChunkManager wcm);

    @Unique private long angelica$biomeHash;
    @Unique private boolean angelica$biomeHashValid;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void angelica$wrapTEMapIfNeeded(CallbackInfo ci) {
        // Wrap the cubic chunks map, since it uses a custom map
        if (ModStatus.isCubicChunksLoaded) {
            this.chunkTileEntityMap = new ConcurrentTileEntityMap(this.chunkTileEntityMap);
        } else {
            this.chunkTileEntityMap = new ConcurrentTileEntityMap();
        }
    }

    @Override
    public ConcurrentTileEntityMap angelica$getConcurrentTEMap() {
        return (ConcurrentTileEntityMap) this.chunkTileEntityMap;
    }

    @Redirect(method = "getTileEntityUnsafe", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$redirectGetTEUnsafe(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$snapshotFirst(map, key);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object angelica$redirectGetTEFunc(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$snapshotFirst(map, key);
    }

    @Unique
    private Object angelica$snapshotFirst(Map<ChunkPosition, TileEntity> map, Object key) {
        final WorldSlice slice = RenderThreadContext.get();
        if (slice != null) {
            final ChunkPosition pos = (ChunkPosition) key;
            final TileEntity te = slice.getTileEntity((this.xPosition << 4) + pos.chunkPosX, pos.chunkPosY, (this.zPosition << 4) + pos.chunkPosZ);
            if (te != null) return te;
        }
        return map.get(key);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Lnet/minecraft/block/Block;hasTileEntity(I)Z"), remap = false)
    private boolean angelica$noWorkerTileEntityCreation(Block block, int meta) {
        if (RenderThreadContext.hasWorldSlice()) return false;
        return block.hasTileEntity(meta);
    }

    @Redirect(method = "func_150806_e", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object angelica$deferRemoveFunc150806e(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    @Redirect(method = "getTileEntityUnsafe", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$deferRemoveGetTEUnsafe(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    @Redirect(method = "removeInvalidTileEntity", at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"), remap = false)
    private Object angelica$deferRemoveInvalidTE(Map<ChunkPosition, TileEntity> map, Object key) {
        return angelica$deferRemoveImpl(map, key);
    }

    private Object angelica$deferRemoveImpl(Map<ChunkPosition, TileEntity> map, Object key) {
        if (!RenderThreadContext.hasWorldSlice()) return map.remove(key);
        ((ConcurrentTileEntityMap) map).queueInvalidation((ChunkPosition) key);
        return null;
    }

    // Per block ID: 0 = not probed; PROBED | bit m set if hasTileEntity(m), m in 0..15; -1 = probe threw, always ask
    @Unique private static final int ANGELICA$PROBED = 1 << 16;
    @Unique private static final int[] angelica$teMasks = new int[65536];
    // IDs can be remapped between worlds
    @Unique private static WeakReference<World> angelica$teMaskWorld = new WeakReference<>(null);
    @Unique private static boolean angelica$eidScanSupported = true;

    @Unique
    private static int angelica$probeTeMask(Block block) {
        int mask = ANGELICA$PROBED;
        if (block == Blocks.air) return mask;
        try {
            for (int meta = 0; meta < 16; meta++) {
                if (block.hasTileEntity(meta)) mask |= 1 << meta;
            }
        } catch (Throwable t) {
            return -1;
        }
        return mask;
    }

    @Unique
    private void angelica$createTileEntity(Block block, int meta, int x, int worldY, int z, boolean hasExistingTEs) {
        if (hasExistingTEs) {
            final ChunkPosition pos = new ChunkPosition(x, worldY, z);
            final TileEntity existing = this.chunkTileEntityMap.get(pos);
            if (existing != null && !existing.isInvalid()) return;
        }
        final TileEntity te = block.createTileEntity(this.worldObj, meta);
        if (te != null) {
            te.xCoord = (this.xPosition << 4) + x;
            te.yCoord = worldY;
            te.zCoord = (this.zPosition << 4) + z;
            AwaitingDescriptor.begin(te);
            this.addTileEntity(te);
        }
    }

    /** Reads the EndlessIDs arrays directly and skips IDs that have no tile entity for any metadata in 0..15. */
    @Unique
    private void angelica$scanExtendedSection(ExtendedBlockStorage section, int baseY, boolean hasExistingTEs) {
        final SubChunkBlockHook hook = (SubChunkBlockHook) (Object) section;
        final byte[] b1 = hook.eid$getB1();
        final NibbleArray low = hook.eid$getB2Low();
        final NibbleArray high = low != null ? hook.eid$getB2High() : null;
        final byte[] b2Low = low != null ? low.data : null;
        final byte[] b2High = high != null ? high.data : null;
        final byte[] b3 = high != null ? hook.eid$getB3() : null;
        final byte[] metaLow = hook.eid$getM1Low().data;
        final boolean extendedMeta = hook.eid$getM1High() != null;

        for (int idx = 0; idx < 4096; idx++) {
            final int id = EndlessIDsCompat.blockId(b1, b2Low, b2High, b3, idx);
            if (id == 0) continue;

            int mask = id < angelica$teMasks.length ? angelica$teMasks[id] : -1;
            if (mask == ANGELICA$PROBED && !extendedMeta) continue;
            final Block block = Block.getBlockById(id);
            if (block == null) continue;
            if (mask == 0) {
                mask = angelica$teMasks[id] = angelica$probeTeMask(block);
                if (mask == ANGELICA$PROBED && !extendedMeta) continue;
            }

            final int x = idx & 15;
            final int y = idx >> 8;
            final int z = idx >> 4 & 15;
            final int meta = extendedMeta ? section.getExtBlockMetadata(x, y, z) : EndlessIDsCompat.nibble(metaLow, idx);
            if (mask != -1 && meta < 16 ? (mask & 1 << meta) != 0 : block.hasTileEntity(meta)) {
                angelica$createTileEntity(block, meta, x, baseY + y, z, hasExistingTEs);
            }
        }
    }

    @Inject(method = "fillChunk", at = @At("RETURN"))
    private void angelica$createTileEntities(byte[] data, int primaryBitMask, int addBitMask, boolean groundUp, CallbackInfo ci) {
        final ConcurrentTileEntityMap map = (ConcurrentTileEntityMap) this.chunkTileEntityMap;
        map.writeLock();
        try {
            final boolean hasExistingTEs = !this.chunkTileEntityMap.isEmpty();

            if (angelica$teMaskWorld.get() != this.worldObj) {
                Arrays.fill(angelica$teMasks, 0);
                angelica$teMaskWorld = new WeakReference<>(this.worldObj);
            }

            for (int sectionY = 0; sectionY < this.storageArrays.length; sectionY++) {
                if ((primaryBitMask & (1 << sectionY)) == 0) continue;

                final ExtendedBlockStorage section = this.storageArrays[sectionY];
                if (section == null || section.isEmpty()) continue;

                if (ModStatus.isPalettizedLoaded) {
                    PaletteQueries.forEachBlock(
                        (Chunk) (Object) this,
                        section,
                        state -> state.getBlock().hasTileEntity(state.getMetadata()),
                        (state, x, y, z) -> angelica$createTileEntity(state.getBlock(), state.getMetadata(), x & 15, y, z & 15, hasExistingTEs));
                    continue;
                }

                final int baseY = sectionY << 4;
                // EndlessIDs only adds the hook with extendBlockItem=true (and eid$ getters require 1.6+)
                if (ModStatus.isEIDLoaded && angelica$eidScanSupported && (Object) section instanceof SubChunkBlockHook) {
                    try {
                        angelica$scanExtendedSection(section, baseY, hasExistingTEs);
                        continue;
                    } catch (NoSuchMethodError e) {
                        angelica$eidScanSupported = false;
                    }
                }
                for (int y = 0; y < 16; y++) {
                    final int worldY = baseY + y;
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            final Block block = section.getBlockByExtId(x, y, z);
                            if (block == null) continue;
                            final int meta = section.getExtBlockMetadata(x, y, z);
                            if (block.hasTileEntity(meta)) {
                                angelica$createTileEntity(block, meta, x, worldY, z, hasExistingTEs);
                            }
                        }
                    }
                }
            }
        } finally {
            map.writeUnlock();
        }
    }

    @Inject(method = "fillChunk", at = @At("RETURN"))
    private void angelica$onBiomesFilled(byte[] data, int primaryBitMask, int addBitMask, boolean groundUp, CallbackInfo ci) {
        if (!groundUp || !this.worldObj.isRemote) return;
        final long hash = angelica$hashBiomes();
        if (!this.angelica$biomeHashValid) {
            this.angelica$biomeHashValid = true;
            this.angelica$biomeHash = hash;
            return;
        }
        if (hash == this.angelica$biomeHash) return;
        this.angelica$biomeHash = hash;
        ChunkBiomeDataChangedEvent.post(this.xPosition, this.zPosition);
    }

    @Unique
    private long angelica$hashBiomes() {
        final WorldChunkManager wcm = this.worldObj.getWorldChunkManager();
        long hash = Fnv1a64.initialState();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                hash = Fnv1a64.hashStep(hash, getBiomeGenForWorldCoords(x, z, wcm).biomeID);
            }
        }
        return hash;
    }
}
