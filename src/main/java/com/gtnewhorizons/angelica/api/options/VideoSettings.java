package com.gtnewhorizons.angelica.api.options;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public final class VideoSettings {

    private static final List<ModOption> OPTIONS = new CopyOnWriteArrayList<>();

    private VideoSettings() {}

    /**
     * Starts building an on/off option for the video settings. It goes on the Mods page under the mod's name, unless the
     * builder sets a page or a section. {@code nameKey}, the titles and the tooltip are lang keys. Register during init.
     */
    public static BooleanOption.Builder booleanOption(String modId, String nameKey) {
        return new BooleanOption.Builder(modId, nameKey);
    }

    /** Like {@link #booleanOption}, but a slider. It needs a range. */
    public static IntOption.Builder intOption(String modId, String nameKey) {
        return new IntOption.Builder(modId, nameKey);
    }

    public static List<ModOption> options() {
        return Collections.unmodifiableList(OPTIONS);
    }

    public static List<BooleanOption> booleanOptions() {
        return OPTIONS.stream().filter(BooleanOption.class::isInstance).map(BooleanOption.class::cast).toList();
    }

    static synchronized void register(ModOption option) {
        Objects.requireNonNull(option.tooltipKey, "tooltip must be set before register()");
        for (ModOption existing : OPTIONS) {
            if (existing.getModId().equals(option.getModId()) && existing.getNameKey().equals(option.getNameKey())) {
                throw new IllegalStateException("Video setting '" + option.getModId() + ":" + option.getNameKey() + "' already registered");
            }
        }
        OPTIONS.add(option);
    }
}
