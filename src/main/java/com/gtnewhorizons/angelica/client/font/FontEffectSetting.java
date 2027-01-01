package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.config.AngelicaConfig;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The six original switches keep their config fields. Other registrations default to enabled,
 * so the file needs only the IDs the player has turned off, even for mods installed later.
 */
public record FontEffectSetting(String key, BooleanSupplier read, Consumer<Boolean> write) {

    private static String[] loaded;
    private static Set<String> disabled = Set.of();
    private static int generation;

    public static FontEffectSetting forId(String id) {
        final String key = "options.angelica.texteffects." + id.replace(':', '.');
        return new FontEffectSetting(key, () -> isEnabled(id), value -> setEnabled(id, value));
    }

    public static int generation() {
        if (loaded != AngelicaConfig.disabledFontEffects) {
            loaded = AngelicaConfig.disabledFontEffects;
            disabled = Set.copyOf(Arrays.asList(loaded));
            generation++;
        }
        return generation;
    }

    public static boolean isEnabled(String id) {
        generation();
        return !disabled.contains(id);
    }

    private static void setEnabled(String id, boolean value) {
        if (isEnabled(id) == value) return;
        final var next = new LinkedHashSet<>(Arrays.asList(loaded));
        if (value) next.remove(id);
        else next.add(id);
        AngelicaConfig.disabledFontEffects = next.toArray(String[]::new);
    }
}
