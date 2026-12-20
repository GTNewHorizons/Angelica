package net.coderbot.iris.uniforms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaBiomeListTest {
    private static final Map<String, Integer> IDS = VanillaBiomeList.getIdsByName();

    @ParameterizedTest
    @ValueSource(strings = {
        "THE_VOID PLAINS SUNFLOWER_PLAINS SNOWY_PLAINS ICE_SPIKES DESERT SWAMP MANGROVE_SWAMP FOREST FLOWER_FOREST BIRCH_FOREST DARK_FOREST PALE_GARDEN",
        "OLD_GROWTH_BIRCH_FOREST OLD_GROWTH_PINE_TAIGA OLD_GROWTH_SPRUCE_TAIGA TAIGA SNOWY_TAIGA SAVANNA SAVANNA_PLATEAU",
        "WINDSWEPT_HILLS WINDSWEPT_GRAVELLY_HILLS WINDSWEPT_FOREST WINDSWEPT_SAVANNA JUNGLE SPARSE_JUNGLE BAMBOO_JUNGLE BADLANDS ERODED_BADLANDS WOODED_BADLANDS",
        "MEADOW CHERRY_GROVE GROVE SNOWY_SLOPES FROZEN_PEAKS JAGGED_PEAKS STONY_PEAKS RIVER FROZEN_RIVER BEACH SNOWY_BEACH STONY_SHORE",
        "WARM_OCEAN LUKEWARM_OCEAN DEEP_LUKEWARM_OCEAN OCEAN DEEP_OCEAN COLD_OCEAN DEEP_COLD_OCEAN FROZEN_OCEAN DEEP_FROZEN_OCEAN MUSHROOM_FIELDS",
        "DRIPSTONE_CAVES LUSH_CAVES DEEP_DARK NETHER_WASTES WARPED_FOREST CRIMSON_FOREST SOUL_SAND_VALLEY BASALT_DELTAS",
        "THE_END END_HIGHLANDS END_MIDLANDS SMALL_END_ISLANDS END_BARRENS"
    })
    void definesEveryModernName(String names) {
        final List<String> missing = Arrays.stream(names.split(" ")).filter(name -> !IDS.containsKey(name)).toList();
        assertTrue(missing.isEmpty(), missing.toString());
    }

    @ParameterizedTest(name = "{0} reports as {1}")
    @CsvSource({"13, SNOWY_PLAINS", "31, SNOWY_TAIGA", "39, BADLANDS", "158, SNOWY_TAIGA", "162, WINDSWEPT_GRAVELLY_HILLS", "165, ERODED_BADLANDS", "8, NETHER_WASTES"})
    void mergedBiomesReportTheMainBiome(int id, String modernName) {
        assertEquals(IDS.get(modernName), VanillaBiomeList.getMergedBiomeId(id));
    }

    @Test
    void otherIdsAreUnchanged() {
        assertTrue(IntStream.of(-1, 40, 127, 161, 255, 256, 40000).allMatch(id -> VanillaBiomeList.getMergedBiomeId(id) == id));
    }
}
