package com.gtnewhorizons.angelica.client.gui;

import com.gtnewhorizons.angelica.client.font.ColorCodeUtils;
import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry.Entry;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import net.minecraft.client.resources.I18n;

public class FontEffectLabels {

    private FontEffectLabels() {}

    public static String name(Entry entry) {
        final String key = entry.setting().key();
        final String name = I18n.format(key);
        return key.equals(name) ? entry.id() : name;
    }

    public static String tooltip(Entry entry) {
        final String key = entry.setting().key() + ".tooltip";
        final String example = usage(entry);
        final String help = I18n.format(key, example);
        if (help.equals(key)) return I18n.format("options.angelica.texteffects.effect.tooltip", entry.id(), example);
        return entry.code() == 'x' ? help : help + " " + example;
    }

    private static String usage(Entry entry) {
        final String example = switch (entry.code()) {
            case 'x' -> "&#RRGGBB";
            case 'g' -> "&g&#start&#end";
            case 'u' -> "&u&#RRGGBB";
            case '\0' -> {
                final String alias = FontEffectFormat.aliasFor(entry.id());
                yield "&{" + (alias.isEmpty() ? entry.id() : alias) + "}";
            }
            default -> "&" + entry.code();
        };
        // Keep examples literal when the tooltip is wrapped and drawn again.
        return AngelicaConfig.enableFontRenderer ? example.replace('&', ColorCodeUtils.ESCAPED_AMPERSAND) : example;
    }
}
