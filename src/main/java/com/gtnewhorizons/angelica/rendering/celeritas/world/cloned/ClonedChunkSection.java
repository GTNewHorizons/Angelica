package com.gtnewhorizons.angelica.rendering.celeritas.world.cloned;

import com.gtnewhorizons.angelica.api.BlockLightProvider;
import com.gtnewhorizons.angelica.api.SectionLightData;
import com.gtnewhorizons.angelica.compat.ExtendedBlockStorageExt;
import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.compat.lotr.LOTRCompat;
import com.gtnewhorizons.angelica.compat.cubicchunks.CubicChunksAPI;
import com.gtnewhorizons.angelica.compat.mojang.ChunkSectionPos;
import com.gtnewhorizons.angelica.mixins.interfaces.IChunkTileEntityMapHolder;
import com.gtnewhorizons.angelica.utils.ConcurrentTileEntityMap;
import com.gtnewhorizons.liquidlogged.api.LiquidLoggedAPI;
import com.gtnewhorizons.liquidlogged.api.LiquidLoggedBlockAccess;
import com.gtnewhorizons.liquidlogged.api.SectionFluidsView;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import mega.fluidlogged.internal.mixin.hook.FLSubChunk;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.fluids.Fluid;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;

public class ClonedChunkSection {

    private static final ExtendedBlockStorage EMPTY_SECTION = new ExtendedBlockStorage(0, false);
    private static final int SECTION_BLOCK_LENGTH = 16;
    private static final int BIOME_DATA_LENGTH = SECTION_BLOCK_LENGTH * SECTION_BLOCK_LENGTH;

    private final ClonedChunkSectionCache backingCache;
    private final World world;

    private ChunkSectionPos pos;
    private ExtendedBlockStorageExt data;
    private final BiomeGenBase[] biomeData = new BiomeGenBase[BIOME_DATA_LENGTH];
    private SectionLightData sectionLightData;
    private boolean absent;
    private final Short2ObjectOpenHashMap<TileEntity> tileEntities;

    // Fluids stored in blocks by LiquidLogged, indexed y << 8 | z << 4 | x; null when the section holds none
    private Fluid[] liquidLoggedFluids;
    private byte[] liquidLoggedFluidLevels;

    private long lastUsedTimestamp = Long.MAX_VALUE;

    int refs;
    boolean cached;

    ClonedChunkSection(ClonedChunkSectionCache backingCache, World world) {
        this.backingCache = backingCache;
        this.world = world;
        this.tileEntities = new Short2ObjectOpenHashMap<>();
    }

    public void init(ChunkSectionPos pos) {
        if (refs != 0 || cached) throw new IllegalStateException("Reusing a live ClonedChunkSection (refs=" + refs + ", cached=" + cached + ")");
        final Chunk chunk = world.getChunkFromChunkCoords(pos.x, pos.z);

        if (chunk == null) {
            throw new RuntimeException("Couldn't retrieve chunk at " + pos.toChunkPos());
        }

        ExtendedBlockStorage section;

        if (ModStatus.isCubicChunksLoaded) {
            section = CubicChunksAPI.getCubeStorage(world, pos.x, pos.y, pos.z);
        } else {
            section = getChunkSection(chunk, pos);
        }

        final boolean wasAbsent = this.absent;
        this.absent = section == null;
        if (this.absent) {
            section = EMPTY_SECTION;
        }

        this.pos = pos;
        final boolean hasSky = !this.absent && !world.provider.hasNoSky;
        if (this.data == null) {
            this.data = new ExtendedBlockStorageExt(chunk, section, hasSky);
        } else if (!this.absent || !wasAbsent) {
            this.data.copyFrom(chunk, section, hasSky);
        }

        if (ModStatus.isLiquidLoggedLoaded) {
            copyLiquidLoggedFluids(section);
        }

        copyBlockEntities(chunk, pos);

        fillBiomeData(chunk);

        this.sectionLightData = BlockLightProvider.getInstance().prepareSectionData(chunk, pos.y);
    }

    private void fillBiomeData(Chunk chunk) {
        if (LOTRCompat.isLotrProvider(world.provider)) {
            for (int z = pos.getMinZ(); z <= pos.getMaxZ(); z++) {
                for (int x = pos.getMinX(); x <= pos.getMaxX(); x++) {
                    this.biomeData[((z & 15) << 4) | (x & 15)] = world.getBiomeGenForCoords(x, z);
                }
            }
        } else {
            final WorldChunkManager wcm = world.getWorldChunkManager();
            for (int lz = 0; lz < SECTION_BLOCK_LENGTH; lz++) {
                for (int lx = 0; lx < SECTION_BLOCK_LENGTH; lx++) {
                    this.biomeData[(lz << 4) | lx] = chunk.getBiomeGenForWorldCoords(lx, lz, wcm);
                }
            }
        }
    }

    private void copyBlockEntities(Chunk chunk, ChunkSectionPos pos) {
        this.tileEntities.clear();

        final ConcurrentTileEntityMap map = ((IChunkTileEntityMapHolder) chunk).angelica$getConcurrentTEMap();

        map.readLock();
        try {
            map.forEachInYRange(pos.getMinY(), pos.getMaxY(), entry -> {
                final ChunkPosition tePos = entry.getKey();
                this.tileEntities.put(
                    ChunkSectionPos.packLocal(tePos.chunkPosX & 15, tePos.chunkPosY & 15, tePos.chunkPosZ & 15),
                    entry.getValue()
                );
            });
        } finally {
            map.readUnlock();
        }
    }

    public Block getBlock(int x, int y, int z) {
        return data.getBlockByExtId(x, y, z);
    }

    public int getBlockMetadata(int x, int y, int z) {
        return data.getExtBlockMetadata(x, y, z);
    }

    private void copyLiquidLoggedFluids(ExtendedBlockStorage section) {
        final SectionFluidsView view = LiquidLoggedAPI.getSection(section);
        if (view == null || view.isEmpty()) {
            this.liquidLoggedFluids = null;
            this.liquidLoggedFluidLevels = null;
            return;
        }
        if (this.liquidLoggedFluids == null) {
            this.liquidLoggedFluids = new Fluid[SECTION_BLOCK_LENGTH * SECTION_BLOCK_LENGTH * SECTION_BLOCK_LENGTH];
        }
        view.copyTo(this.liquidLoggedFluids);

        final MethodHandle getter = LiquidLoggedLevels.GETTER;
        if (getter == null) {
            return;
        }
        final int minX = this.pos.getMinX();
        final int minY = this.pos.getMinY();
        final int minZ = this.pos.getMinZ();
        try {
            final LiquidLoggedBlockAccess access = (LiquidLoggedBlockAccess) this.world;
            for (int i = 0; i < this.liquidLoggedFluids.length; i++) {
                final int level = this.liquidLoggedFluids[i] == null ? 0
                    : (int) getter.invokeExact(access, minX + (i & 15), minY + (i >> 8), minZ + ((i >> 4) & 15));
                if (level != 0 && this.liquidLoggedFluidLevels == null) {
                    this.liquidLoggedFluidLevels = new byte[this.liquidLoggedFluids.length];
                }
                if (this.liquidLoggedFluidLevels != null) {
                    this.liquidLoggedFluidLevels[i] = (byte) level;
                }
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("Could not read LiquidLogged fluid levels", e);
        }
    }

    private static final class LiquidLoggedLevels {
        private static final MethodHandle GETTER = findGetter();

        private static MethodHandle findGetter() {
            try {
                return MethodHandles.publicLookup().findVirtual(LiquidLoggedBlockAccess.class, "liquidlogged$getFluidLevel",
                    MethodType.methodType(int.class, int.class, int.class, int.class));
            } catch (NoSuchMethodException e) {
                return null;
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public int getFluidLevel(int x, int y, int z) {
        return this.liquidLoggedFluidLevels == null ? 0 : this.liquidLoggedFluidLevels[y << 8 | z << 4 | x];
    }

    public Fluid getFluid(int x, int y, int z) {
        if (ModStatus.isLiquidLoggedLoaded) {
            return this.liquidLoggedFluids != null ? this.liquidLoggedFluids[y << 8 | z << 4 | x] : null;
        }
        if (ModStatus.isFluidLoggedLoaded) {
            return ((FLSubChunk) data).fl$getFluid(x, y, z);
        }
        return null;
    }

    public NibbleArray getLightArray(EnumSkyBlock type) {
        if (type == EnumSkyBlock.Sky) {
            return (!world.provider.hasNoSky && data.hasSky) ? data.getSkylightArray() : null;
        }
        return data.getBlocklightArray();
    }

    public SectionLightData getSectionLightData() {
        return this.sectionLightData;
    }

    public boolean isAbsent() {
        return this.absent;
    }

    public BiomeGenBase[] getBiomeData() {
        return this.biomeData;
    }

    public BiomeGenBase getBiomeForNoiseGen(int x, int z) {
        return this.biomeData[(x & 15) | ((z & 15) << 4)];
    }

    public TileEntity getBlockEntity(int x, int y, int z) {
        return this.tileEntities.get(ChunkSectionPos.packLocal(x, y, z));
    }

    public ChunkSectionPos getPosition() {
        return this.pos;
    }

    public ExtendedBlockStorageExt getData() {
        return this.data;
    }

    public ClonedChunkSectionCache getBackingCache() {
        return this.backingCache;
    }

    public long getLastUsedTimestamp() {
        return this.lastUsedTimestamp;
    }

    public void setLastUsedTimestamp(long timestamp) {
        this.lastUsedTimestamp = timestamp;
    }

    public static boolean isOutOfBuildLimitVertically(World world, int y) {
        if (ModStatus.isCubicChunksLoaded) {
            return y < CubicChunksAPI.getMinHeight(world) || y >= CubicChunksAPI.getMaxHeight(world);
        }
        return y < 0 || y >= 256;
    }

    private ExtendedBlockStorage getChunkSection(Chunk chunk, ChunkSectionPos pos) {
        if (!isOutOfBuildLimitVertically(this.world, ChunkSectionPos.getBlockCoord(pos.y))) {
            return chunk.getBlockStorageArray()[pos.y];
        }
        return null;
    }
}
