package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import me.jellysquid.mods.sodium.client.gui.options.Option;
import me.jellysquid.mods.sodium.client.gui.options.OptionFlag;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.AngelicaOptionsStorage;
import net.minecraft.client.resources.I18n;

public class CompatibilityOptionPages {

    private static final AngelicaOptionsStorage angelicaOpts = new AngelicaOptionsStorage();

    public static OptionImpl<AngelicaConfig, Boolean> precisePosition() {
        return OptionImpl.createBuilder(boolean.class, angelicaOpts)
            .setName(I18n.format("options.angelica.precisePosition"))
            .setTooltip(I18n.format("options.angelica.precisePosition.tooltip"))
            .setControl(TickBoxControl::new)
            .setBinding((opts, value) -> AngelicaConfig.precisePosition = value, opts -> AngelicaConfig.precisePosition)
            .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
            .build();
    }

    public static OptionPage compatibility(Option<?> precisePosition) {
        return new OptionPage(I18n.format("options.angelica.compatibility.page"), ImmutableList.of(OptionGroup.createBuilder().add(precisePosition).build()));
    }
}
