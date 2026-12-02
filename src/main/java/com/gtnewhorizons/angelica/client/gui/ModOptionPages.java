package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.api.options.BooleanOption;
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
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import net.minecraft.client.resources.I18n;

public class ModOptionPages {

    public static boolean hasOptions() {
        return !VideoSettings.booleanOptions().isEmpty();
    }

    public static OptionPage mods() {
        Map<String, List<BooleanOption>> byMod = new LinkedHashMap<>();
        for (BooleanOption option : VideoSettings.booleanOptions()) {
            byMod.computeIfAbsent(option.getModId(), k -> new ArrayList<>()).add(option);
        }
        ImmutableList.Builder<OptionGroup> groups = ImmutableList.builder();
        for (List<BooleanOption> options : byMod.values()) {
            Set<Runnable> saves = new LinkedHashSet<>();
            for (BooleanOption option : options) {
                saves.add(option.getSave());
            }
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
            for (BooleanOption option : options) {
                group.add(OptionImpl.createBuilder(boolean.class, storage)
                    .setName(I18n.format(option.getNameKey()))
                    .setTooltip(I18n.format(option.getTooltipKey()))
                    .setControl(TickBoxControl::new)
                    .setBinding((data, value) -> option.setValue(value), data -> option.getValue())
                    .build());
            }
            groups.add(group.build());
        }
        return new OptionPage(I18n.format("options.angelica.mods.page"), groups.build());
    }
}
