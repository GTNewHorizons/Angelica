package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.api.options.BooleanOption;
import com.gtnewhorizons.angelica.api.options.IntOption;
import com.gtnewhorizons.angelica.api.options.ModOption;
import com.gtnewhorizons.angelica.api.options.VideoSettings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import net.minecraft.client.resources.I18n;

public class ModOptionPages {

    public static boolean hasOptions() {
        return !VideoSettings.options().isEmpty();
    }

    public static OptionPage mods() {
        Map<String, List<ModOption>> byMod = new LinkedHashMap<>();
        for (ModOption option : VideoSettings.options()) {
            byMod.computeIfAbsent(option.getModId(), k -> new ArrayList<>()).add(option);
        }
        ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
        for (List<ModOption> options : byMod.values()) {
            Set<Runnable> saves = new LinkedHashSet<>();
            OptionStorage<Void> storage = new OptionStorage<Void>() {
                @Override
                public Void getData() {
                    return null;
                }

                @Override
                public void save() {
                    saves.forEach(Runnable::run);
                }
            };
            OptionGroup.Builder group = OptionGroup.createBuilder();
            for (ModOption option : options) {
                saves.add(option.getSave());
                switch (option) {
                    case BooleanOption toggle -> group.add(option(boolean.class, storage, toggle)
                        .setControl(TickBoxControl::new)
                        .setBinding((data, value) -> toggle.setValue(value), data -> toggle.getValue())
                        .build());
                    case IntOption slider -> group.add(option(int.class, storage, slider)
                        .setControl(control -> new SliderControl(control, slider.getMin(), slider.getMax(), 1, slider::formatValue))
                        .setBinding((data, value) -> slider.setValue(value), data -> slider.getValue())
                        .build());
                }
            }
            groups.add(group.build());
        }
        return new OptionPage(I18n.format("options.angelica.mods.page"), groups.build());
    }

    private static <T> OptionImpl.Builder<Void, T> option(Class<T> type, OptionStorage<Void> storage, ModOption option) {
        return OptionImpl.createBuilder(type, storage)
            .setName(I18n.format(option.getNameKey()))
            .setTooltip(I18n.format(option.getTooltipKey()));
    }
}
