package com.gtnewhorizons.angelica.api.options;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public final class VideoSettings {

    private static final List<BooleanOption> BOOLEAN_OPTIONS = new CopyOnWriteArrayList<>();

    private VideoSettings() {}

    /**
     * Starts building an on/off option for the Mods page of the video settings. {@code nameKey} and the tooltip are
     * lang keys. Options are grouped by {@code modId}. Register during init.
     */
    public static BooleanOption.Builder booleanOption(String modId, String nameKey) {
        return new BooleanOption.Builder(Objects.requireNonNull(modId, "modId"), Objects.requireNonNull(nameKey, "nameKey"));
    }

    public static List<BooleanOption> booleanOptions() {
        return Collections.unmodifiableList(BOOLEAN_OPTIONS);
    }

    static synchronized void register(BooleanOption option) {
        for (BooleanOption existing : BOOLEAN_OPTIONS) {
            if (existing.getModId().equals(option.getModId()) && existing.getNameKey().equals(option.getNameKey())) {
                throw new IllegalStateException("Video setting '" + option.getModId() + ":" + option.getNameKey() + "' already registered");
            }
        }
        BOOLEAN_OPTIONS.add(option);
    }
}
