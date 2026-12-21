package com.gtnewhorizons.angelica.rendering.particles;

import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.mixins.interfaces.ParticleExtension;
import com.gtnewhorizons.angelica.render.WeatherRenderer;
import com.gtnewhorizons.angelica.rendering.BlockMaterialAttribute;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.block.Block;
import net.minecraft.client.particle.EntityAuraFX;
import net.minecraft.client.particle.EntityBreakingFX;
import net.minecraft.client.particle.EntityBubbleFX;
import net.minecraft.client.particle.EntityCloudFX;
import net.minecraft.client.particle.EntityCritFX;
import net.minecraft.client.particle.EntityEnchantmentTableParticleFX;
import net.minecraft.client.particle.EntityExplodeFX;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityFireworkOverlayFX;
import net.minecraft.client.particle.EntityFireworkSparkFX;
import net.minecraft.client.particle.EntityFishWakeFX;
import net.minecraft.client.particle.EntityFlameFX;
import net.minecraft.client.particle.EntityFootStepFX;
import net.minecraft.client.particle.EntityHeartFX;
import net.minecraft.client.particle.EntityHugeExplodeFX;
import net.minecraft.client.particle.EntityLargeExplodeFX;
import net.minecraft.client.particle.EntityLavaFX;
import net.minecraft.client.particle.EntityNoteFX;
import net.minecraft.client.particle.EntityPortalFX;
import net.minecraft.client.particle.EntityRainFX;
import net.minecraft.client.particle.EntityReddustFX;
import net.minecraft.client.particle.EntitySmokeFX;
import net.minecraft.client.particle.EntitySnowShovelFX;
import net.minecraft.client.particle.EntitySpellParticleFX;
import net.minecraft.client.particle.EntitySplashFX;
import net.minecraft.client.particle.EntitySuspendFX;
import net.minecraft.util.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** particle.properties ids. Packs use modern names, 1.7.10 spawns particles by its own names or builds them directly. */
public final class ParticleIds {

    private static final Object2ObjectOpenHashMap<String, NamespacedId> BY_NAME = new Object2ObjectOpenHashMap<>();
    private static final Reference2ObjectOpenHashMap<Class<?>, NamespacedId> BY_CLASS = new Reference2ObjectOpenHashMap<>();

    private static final NamespacedId BLOCK = new NamespacedId("block");
    private static final NamespacedId WEATHER_RAIN = new NamespacedId("weather_rain");
    private static final NamespacedId WEATHER_SNOW = new NamespacedId("weather_snow");

    static {
        named("hugeexplosion", "explosion_emitter", EntityHugeExplodeFX.class);
        named("largeexplode", "explosion", EntityLargeExplodeFX.class);
        named("fireworksSpark", "firework", EntityFireworkSparkFX.class);
        named("bubble", "bubble", EntityBubbleFX.class);
        named("suspended", "underwater", EntitySuspendFX.class);
        named("depthsuspend", "depthsuspend");
        named("townaura", "mycelium", EntityAuraFX.class);
        named("crit", "crit", EntityCritFX.class);
        named("magicCrit", "enchanted_hit");
        named("smoke", "smoke", EntitySmokeFX.class);
        named("largesmoke", "large_smoke");
        named("mobSpell", "entity_effect");
        named("mobSpellAmbient", "entity_effect");
        named("spell", "effect", EntitySpellParticleFX.class);
        named("instantSpell", "instant_effect");
        named("witchMagic", "witch");
        named("note", "note", EntityNoteFX.class);
        named("portal", "portal", EntityPortalFX.class);
        named("enchantmenttable", "enchant", EntityEnchantmentTableParticleFX.class);
        named("explode", "poof", EntityExplodeFX.class);
        named("snowshovel", "poof", EntitySnowShovelFX.class);
        named("flame", "flame", EntityFlameFX.class);
        named("lava", "lava", EntityLavaFX.class);
        named("footstep", "footstep", EntityFootStepFX.class);
        named("splash", "splash", EntitySplashFX.class);
        named("wake", "fishing", EntityFishWakeFX.class);
        named("cloud", "cloud", EntityCloudFX.class);
        named("reddust", "dust", EntityReddustFX.class);
        named("snowballpoof", "item_snowball");
        named("slime", "item_slime");
        named("dripWater", "dripping_water");
        named("dripLava", "dripping_lava");
        named("heart", "heart", EntityHeartFX.class);
        named("angryVillager", "angry_villager");
        named("happyVillager", "happy_villager");

        BY_CLASS.put(EntityRainFX.class, new NamespacedId("rain"));
        BY_CLASS.put(EntityFireworkOverlayFX.class, new NamespacedId("flash"));
        BY_CLASS.put(EntityBreakingFX.class, new NamespacedId("item"));
    }

    private ParticleIds() {}

    private static void named(String name, String modernName) {
        BY_NAME.put(name, new NamespacedId(modernName));
    }

    private static void named(String name, String modernName, Class<? extends EntityFX> type) {
        named(name, modernName);
        BY_CLASS.put(type, BY_NAME.get(name));
    }

    static int pack(int particleId, int blockId) {
        return ((particleId + 1) & 0xFFFF) | (((blockId + 1) & 0xFFFF) << 16);
    }

    private static int idOf(@Nullable NamespacedId type) {
        final Object2IntFunction<NamespacedId> ids = BlockRenderingSettings.INSTANCE.getParticleIds();
        return ids == null ? -1 : ids.getInt(type);
    }

    public static int forClass(Class<?> type) {
        return pack(idOf(BY_CLASS.get(type)), -1);
    }

    public static int forBlock(Block block, int metadata) {
        return pack(idOf(BLOCK), BlockMaterialAttribute.blockMaterialId(block, metadata));
    }

    public static void tagSpawned(EntityFX fx, String name) {
        final NamespacedId type = BY_NAME.get(name);
        if (type != null) ((ParticleExtension) fx).angelica$setParticleIds(pack(idOf(type), -1));
    }

    public static void bind(int packedIds) {
        GLSMCurrentAttribs.glVertexAttrib4f(ProgramCreator.MC_ENTITY, (packedIds & 0xFFFF) - 1, (packedIds >>> 16) - 1, 0.0F, 1.0F);
    }

    public static void bindWeather(ResourceLocation texture) {
        final NamespacedId type = WeatherRenderer.RAIN_TEXTURE.equals(texture) ? WEATHER_RAIN : WeatherRenderer.SNOW_TEXTURE.equals(texture) ? WEATHER_SNOW : null;
        bind(pack(idOf(type), -1));
    }

    static int weather(boolean rain) {
        return pack(idOf(rain ? WEATHER_RAIN : WEATHER_SNOW), -1);
    }

    public static void bindWeather(boolean rain) {
        bind(weather(rain));
    }
}
