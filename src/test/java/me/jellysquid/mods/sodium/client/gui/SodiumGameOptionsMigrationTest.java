package me.jellysquid.mods.sodium.client.gui;

import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import me.jellysquid.mods.sodium.client.gui.options.named.TranslucencyMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SodiumGameOptionsMigrationTest {

    @ParameterizedTest(name = "{0} -> {2}")
    @CsvSource(delimiter = '|', value = {
        "legacy on      | \"translucency_sorting\": true   | FAST",
        "legacy off     | \"translucency_sorting\": false  | OFF",
        "mode stored    | \"translucency_mode\": \"FANCY\" | FANCY",
        "unknown mode   | \"translucency_mode\": \"BOGUS\" | FAST",
    })
    void migratesTranslucencySetting(String name, String stored, TranslucencyMode expected) {
        final SodiumGameOptions options = SodiumGameOptions.read(new StringReader("{ \"performance\": { " + stored + " } }"));

        assertEquals(expected, options.performance.translucencyMode);
        assertFalse(options.toJson().contains("translucency_sorting"), "the legacy key is dropped on save");
    }

    @ParameterizedTest
    @EnumSource(value = MultiDrawMode.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL"})
    void migratesLegacyMultiDrawDefaultToAuto(MultiDrawMode stored) {
        final SodiumGameOptions options = SodiumGameOptions.read(new StringReader("{ \"advanced\": { \"multi_draw_mode\": \"" + stored + "\" } }"));

        assertEquals(stored == SodiumGameOptions.legacyMultiDrawDefault() ? MultiDrawMode.AUTO : stored, options.advanced.multiDrawMode);
        assertTrue(options.toJson().contains("\"config_version\": 1"), "the migrated config is stamped with the current version");
    }

    @Test
    void keepsVersionedMultiDrawChoice() {
        final MultiDrawMode stored = SodiumGameOptions.legacyMultiDrawDefault();
        final SodiumGameOptions options = SodiumGameOptions.read(new StringReader("{ \"config_version\": 1, \"advanced\": { \"multi_draw_mode\": \"" + stored + "\" } }"));

        assertEquals(stored, options.advanced.multiDrawMode);
    }

    @Test
    void stampsVersionOnUnparsableConfig(@TempDir Path dir) throws IOException {
        final Path path = dir.resolve("angelica-options.json");
        Files.writeString(path, "{ not json");

        assertEquals(1, SodiumGameOptions.load(path).configVersion);
    }
}
