package com.gtnewhorizons.angelica.rendering.particles;

import com.gtnewhorizons.angelica.mixins.interfaces.ParticleExtension;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityFlameFX;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ParticleIdsTest {

    private static final int UNLISTED = ParticleIds.pack(-1, -1);

    private Object2IntFunction<NamespacedId> previousIds;

    private static final class TaggedFx extends EntityFX implements ParticleExtension {

        private int packedIds = ParticleIds.forClass(EntityFlameFX.class);

        TaggedFx() {
            super(null, 0, 0, 0);
        }

        @Override
        public int angelica$getParticleIds() {
            return packedIds;
        }

        @Override
        public void angelica$setParticleIds(int packedIds) {
            this.packedIds = packedIds;
        }
    }

    private static final class ModFlameFx extends EntityFlameFX {

        ModFlameFx() {
            super(null, 0, 0, 0, 0, 0, 0);
        }
    }

    @BeforeEach
    void listFlameAndDust() {
        previousIds = BlockRenderingSettings.INSTANCE.getParticleIds();
        final Object2IntOpenHashMap<NamespacedId> ids = new Object2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        ids.put(new NamespacedId("minecraft:flame"), 60000);
        ids.put(new NamespacedId("dust"), 60016);
        BlockRenderingSettings.INSTANCE.setParticleIds(ids);
    }

    @AfterEach
    void restoreIds() {
        BlockRenderingSettings.INSTANCE.setParticleIds(previousIds);
    }

    @Test
    void classGivesTheDefaultAndModSubclassesStayUnlisted() {
        assertEquals(0, UNLISTED);
        assertEquals(ParticleIds.pack(60000, -1), ParticleIds.forClass(EntityFlameFX.class));
        assertEquals(UNLISTED, ParticleIds.forClass(ModFlameFx.class));
    }

    @Test
    void spawnNameOverridesTheClassDefault() {
        final TaggedFx fx = new TaggedFx();
        ParticleIds.tagSpawned(fx, "blockcrack_1_0");
        assertEquals(ParticleIds.pack(60000, -1), fx.packedIds, "a name outside the table keeps the class default");
        ParticleIds.tagSpawned(fx, "reddust");
        assertEquals(ParticleIds.pack(60016, -1), fx.packedIds);
        ParticleIds.tagSpawned(fx, "smoke");
        assertEquals(UNLISTED, fx.packedIds);
    }

    @Test
    void weatherIdsComeFromTheBranchNotTheTexture() {
        assertEquals(UNLISTED, ParticleIds.weather(true));
        assertEquals(UNLISTED, ParticleIds.weather(false));
        final Object2IntOpenHashMap<NamespacedId> ids = new Object2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        ids.put(new NamespacedId("weather_rain"), 60100);
        ids.put(new NamespacedId("weather_snow"), 60104);
        BlockRenderingSettings.INSTANCE.setParticleIds(ids);
        assertEquals(ParticleIds.pack(60100, -1), ParticleIds.weather(true));
        assertEquals(ParticleIds.pack(60104, -1), ParticleIds.weather(false));
    }
}
