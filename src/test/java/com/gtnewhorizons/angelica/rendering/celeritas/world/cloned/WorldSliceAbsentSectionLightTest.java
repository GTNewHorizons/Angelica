package com.gtnewhorizons.angelica.rendering.celeritas.world.cloned;

import com.gtnewhorizons.angelica.api.BlockLightProvider;
import com.gtnewhorizons.angelica.api.SectionLightData;
import com.gtnewhorizons.angelica.compat.mojang.ChunkSectionPos;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.mixins.interfaces.IChunkTileEntityMapHolder;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice;
import com.gtnewhorizons.angelica.utils.ConcurrentTileEntityMap;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class WorldSliceAbsentSectionLightTest {

    private static final SectionLightData DATA = new SectionLightData() {
        @Override
        public int getRGB(int x, int y, int z) {
            return BlockLightProvider.packRGB(3, 9, 5);
        }

        @Override
        public int getSkyRGB(int x, int y, int z) {
            return BlockLightProvider.packRGB(7, 2, 4);
        }
    };

    private SodiumGameOptions previousOptions;
    private BlockLightProvider previousProvider;

    @BeforeEach
    void registerProvider() {
        previousOptions = Reflect.getStatic(ClientProxy.class, "CONFIG");
        Reflect.setStatic(ClientProxy.class, "CONFIG", new SodiumGameOptions());
        previousProvider = BlockLightProvider.getInstance();
        final BlockLightProvider provider = new BlockLightProvider() {
            @Override
            public int getBlockLightRGB(IBlockAccess blockAccess, int x, int y, int z) {
                return -1;
            }

            @Override
            public SectionLightData prepareSectionData(Chunk chunk, int sectionY) {
                return DATA;
            }
        };
        Reflect.setStatic(BlockLightProvider.Holder.class, "INSTANCE", provider);
    }

    @AfterEach
    void restore() {
        Reflect.setStatic(BlockLightProvider.Holder.class, "INSTANCE", previousProvider);
        Reflect.setStatic(ClientProxy.class, "CONFIG", previousOptions);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void missingSectionReturnsProviderBrightness(boolean hasNoSky) {
        final WorldClient world = mock(WorldClient.class);
        final WorldProvider worldProvider = mock(WorldProvider.class);
        worldProvider.hasNoSky = hasNoSky;
        Reflect.set(world, "provider", worldProvider);
        when(world.getWorldChunkManager()).thenReturn(mock(WorldChunkManager.class));

        final ExtendedBlockStorage[] storage = new ExtendedBlockStorage[16];
        storage[1] = new ExtendedBlockStorage(16, true);
        storage[1].setExtBlocklightValue(0, 0, 0, 2);
        storage[1].setExtSkylightValue(0, 0, 0, 11);
        final Chunk chunk = mock(Chunk.class, withSettings().extraInterfaces(IChunkTileEntityMapHolder.class));
        when(chunk.getBlockStorageArray()).thenReturn(storage);
        when(((IChunkTileEntityMapHolder) chunk).angelica$getConcurrentTEMap()).thenReturn(mock(ConcurrentTileEntityMap.class));

        final ClonedChunkSection[] sections = new ClonedChunkSection[64];
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    final ClonedChunkSection section = new ClonedChunkSection(null, world);
                    when(world.getChunkFromChunkCoords(x - 1, z - 1)).thenReturn(chunk);
                    section.init(ChunkSectionPos.from(x - 1, y, z - 1));
                    sections[WorldSlice.getLocalSectionIndex(x, y, z)] = section;
                }
            }
        }
        final WorldSlice slice = new WorldSlice(world);
        slice.copyData(new ChunkRenderContext(ChunkSectionPos.from(0, 1, 0), sections, new StructureBoundingBox(-2, 14, -2, 17, 33, 17)));

        assertEquals(9, slice.getLightLevel(EnumSkyBlock.Block, 0, 32, 0));
        assertEquals(hasNoSky ? 0 : 7, slice.getLightLevel(EnumSkyBlock.Sky, 0, 32, 0));
        assertEquals(2, slice.getLightLevel(EnumSkyBlock.Block, 0, 16, 0));
        assertEquals(hasNoSky ? 0 : 11, slice.getLightLevel(EnumSkyBlock.Sky, 0, 16, 0));
    }
}
