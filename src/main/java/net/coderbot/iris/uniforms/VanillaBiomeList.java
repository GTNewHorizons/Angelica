package net.coderbot.iris.uniforms;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VanillaBiomeList {
    private static final int MUTATION_OFFSET = 128;

    private static final List<String> MISSING_MODERN_BIOMES = List.of(
        "THE_VOID", "MANGROVE_SWAMP", "PALE_GARDEN", "BAMBOO_JUNGLE", "MEADOW", "CHERRY_GROVE", "GROVE", "SNOWY_SLOPES", "FROZEN_PEAKS", "JAGGED_PEAKS", "STONY_PEAKS",
        "WARM_OCEAN", "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN", "DEEP_FROZEN_OCEAN", "DRIPSTONE_CAVES", "LUSH_CAVES", "DEEP_DARK",
        "SOUL_SAND_VALLEY", "CRIMSON_FOREST", "WARPED_FOREST", "BASALT_DELTAS");

    private static final Map<String, Integer> IDS_BY_NAME = new LinkedHashMap<>();
    private static final int[] MERGED_IDS = new int[2 * MUTATION_OFFSET];

    static {
        Arrays.setAll(MERGED_IDS, id -> id);

        biome(0, "OCEAN", "OCEAN");
        biome(1, "PLAINS", "PLAINS");
        biome(2, "DESERT", "DESERT");
        biome(3, "EXTREME_HILLS", "WINDSWEPT_HILLS");
        biome(4, "FOREST", "FOREST");
        biome(5, "TAIGA", "TAIGA");
        biome(6, "SWAMPLAND", "SWAMP");
        biome(7, "RIVER", "RIVER");
        biome(8, "HELL", "NETHER_WASTES");
        biome(9, "SKY", "THE_END");
        biome(10, "FROZEN_OCEAN", "FROZEN_OCEAN");
        biome(11, "FROZEN_RIVER", "FROZEN_RIVER");
        biome(12, "ICE_PLAINS", "SNOWY_PLAINS");
        biome(13, "ICE_MOUNTAINS", "SNOWY_PLAINS");
        biome(14, "MUSHROOM_ISLAND", "MUSHROOM_FIELDS");
        biome(15, "MUSHROOM_ISLAND_SHORE", "MUSHROOM_FIELDS");
        biome(16, "BEACH", "BEACH");
        biome(17, "DESERT_HILLS", "DESERT");
        biome(18, "FOREST_HILLS", "FOREST");
        biome(19, "TAIGA_HILLS", "TAIGA");
        biome(20, "EXTREME_HILLS_EDGE", "WINDSWEPT_HILLS");
        biome(21, "JUNGLE", "JUNGLE");
        biome(22, "JUNGLE_HILLS", "JUNGLE");
        biome(23, "JUNGLE_EDGE", "SPARSE_JUNGLE");
        biome(24, "DEEP_OCEAN", "DEEP_OCEAN");
        biome(25, "STONE_BEACH", "STONY_SHORE");
        biome(26, "COLD_BEACH", "SNOWY_BEACH");
        biome(27, "BIRCH_FOREST", "BIRCH_FOREST");
        biome(28, "BIRCH_FOREST_HILLS", "BIRCH_FOREST");
        biome(29, "ROOFED_FOREST", "DARK_FOREST");
        biome(30, "COLD_TAIGA", "SNOWY_TAIGA");
        biome(31, "COLD_TAIGA_HILLS", "SNOWY_TAIGA");
        biome(32, "MEGA_TAIGA", "OLD_GROWTH_PINE_TAIGA");
        biome(33, "MEGA_TAIGA_HILLS", "OLD_GROWTH_PINE_TAIGA");
        biome(34, "EXTREME_HILLS_PLUS", "WINDSWEPT_FOREST");
        biome(35, "SAVANNA", "SAVANNA");
        biome(36, "SAVANNA_PLATEAU", "SAVANNA_PLATEAU");
        biome(37, "MESA", "BADLANDS");
        biome(38, "MESA_PLATEAU_F", "WOODED_BADLANDS");
        biome(39, "MESA_PLATEAU", "BADLANDS");

        mutation(1, "SUNFLOWER_PLAINS");
        mutation(2, "DESERT");
        mutation(3, "WINDSWEPT_GRAVELLY_HILLS");
        mutation(4, "FLOWER_FOREST");
        mutation(5, "TAIGA");
        mutation(6, "SWAMP");
        mutation(12, "ICE_SPIKES");
        mutation(21, "JUNGLE");
        mutation(23, "SPARSE_JUNGLE");
        mutation(27, "OLD_GROWTH_BIRCH_FOREST");
        mutation(28, "OLD_GROWTH_BIRCH_FOREST");
        mutation(29, "DARK_FOREST");
        mutation(30, "SNOWY_TAIGA");
        mutation(32, "OLD_GROWTH_SPRUCE_TAIGA");
        mutation(34, "WINDSWEPT_GRAVELLY_HILLS");
        mutation(35, "WINDSWEPT_SAVANNA");
        mutation(36, "WINDSWEPT_SAVANNA");
        mutation(37, "ERODED_BADLANDS");
        mutation(38, "WOODED_BADLANDS");
        mutation(39, "BADLANDS");

        for (String name : List.of("SMALL_END_ISLANDS", "END_MIDLANDS", "END_HIGHLANDS", "END_BARRENS")) {
            IDS_BY_NAME.put(name, IDS_BY_NAME.get("THE_END"));
        }
        IDS_BY_NAME.put("SWAMP_HILLS", IDS_BY_NAME.get("SWAMP"));
        for (int i = 0; i < MISSING_MODERN_BIOMES.size(); i++) {
            IDS_BY_NAME.put(MISSING_MODERN_BIOMES.get(i), -1000 - i);
        }
    }

    private VanillaBiomeList() {}

    private static void biome(int id, String name, String modernName) {
        IDS_BY_NAME.put(name, id);
        addModernName(id, modernName);
    }

    private static void mutation(int baseId, String modernName) {
        addModernName(baseId + MUTATION_OFFSET, modernName);
    }

    private static void addModernName(int id, String modernName) {
        final Integer mainId = IDS_BY_NAME.putIfAbsent(modernName, id);
        MERGED_IDS[id] = mainId != null ? mainId : id;
    }

    public static Map<String, Integer> getIdsByName() {
        return Collections.unmodifiableMap(IDS_BY_NAME);
    }

    public static int getMergedBiomeId(int id) {
        return id >= 0 && id < MERGED_IDS.length ? MERGED_IDS[id] : id;
    }
}
