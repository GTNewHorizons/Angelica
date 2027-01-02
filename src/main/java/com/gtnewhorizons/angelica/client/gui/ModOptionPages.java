package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.api.options.BooleanOption;
import com.gtnewhorizons.angelica.api.options.IntOption;
import com.gtnewhorizons.angelica.api.options.ModOption;
import com.gtnewhorizons.angelica.api.options.VideoSettings;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import me.jellysquid.mods.sodium.client.gui.options.Option;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import net.minecraft.client.resources.I18n;

public class ModOptionPages {

    public static List<OptionPage> pages() {
        Map<String, ModStorage> storages = new HashMap<>();
        Map<TitleKey, Map<TitleKey, OptionGroup.Builder>> ownPages = new LinkedHashMap<>();
        Map<TitleKey, OptionGroup.Builder> modsPage = new LinkedHashMap<>();
        for (ModOption option : VideoSettings.options()) {
            String modId = option.getModId();
            ModStorage storage = storages.computeIfAbsent(modId, k -> new ModStorage());
            storage.saves.add(option.getSave());
            Map<TitleKey, OptionGroup.Builder> sections = option.getPageKey() == null ? modsPage
                : ownPages.computeIfAbsent(new TitleKey(modId, option.getPageKey()), k -> new LinkedHashMap<>());
            sections.computeIfAbsent(new TitleKey(modId, option.getSectionKey()), k -> OptionGroup.createBuilder().setTitle(sectionTitle(option)))
                .add(createOption(storage, option));
        }
        List<OptionPage> pages = new ArrayList<>();
        ownPages.forEach((page, sections) -> pages.add(createPage(page.titleKey(), sections)));
        if (!modsPage.isEmpty()) pages.add(createPage("options.angelica.mods.page", modsPage));
        return pages;
    }

    private static OptionPage createPage(String titleKey, Map<TitleKey, OptionGroup.Builder> sections) {
        return new OptionPage(I18n.format(titleKey), ImmutableList.copyOf(sections.values().stream().map(OptionGroup.Builder::build).toList()));
    }

    private static @Nullable String sectionTitle(ModOption option) {
        if (option.getSectionKey() != null) return I18n.format(option.getSectionKey());
        if (option.getPageKey() != null) return null;
        ModContainer mod = Loader.instance().getIndexedModList().get(option.getModId());
        return mod != null ? mod.getName() : option.getModId();
    }

    private static Option<?> createOption(ModStorage storage, ModOption option) {
        return switch (option) {
            case BooleanOption toggle -> option(boolean.class, storage, toggle)
                .setControl(TickBoxControl::new)
                .setBinding((data, value) -> toggle.setValue(value), data -> toggle.getValue())
                .build();
            case IntOption slider -> option(int.class, storage, slider)
                .setControl(control -> new SliderControl(control, slider.getMin(), slider.getMax(), 1, slider::formatValue))
                .setBinding((data, value) -> slider.setValue(value), data -> slider.getValue())
                .build();
        };
    }

    private static <T> OptionImpl.Builder<Void, T> option(Class<T> type, OptionStorage<Void> storage, ModOption option) {
        return OptionImpl.createBuilder(type, storage)
            .setName(I18n.format(option.getNameKey()))
            .setTooltip(I18n.format(option.getTooltipKey()));
    }

    private record TitleKey(String modId, @Nullable String titleKey) {}

    /** One per mod: Apply saves each storage, so one per section would save the same config repeatedly. */
    private static final class ModStorage implements OptionStorage<Void> {

        private final Set<Runnable> saves = new LinkedHashSet<>();

        @Override
        public Void getData() {
            return null;
        }

        @Override
        public void save() {
            this.saves.forEach(Runnable::run);
        }
    }
}
