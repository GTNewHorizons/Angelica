package com.gtnewhorizons.angelica.client.gui;

import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry.Entry;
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
        final String code = "\\&" + entry.code();
        final String help = I18n.format(key, entry.code() == 'x' ? "\\&#RRGGBB" : code);
        if (!help.equals(key)) {
            return switch (entry.code()) {
                case 'x' -> help;
                case 'g' -> help + " \\&g\\&#start\\&#end";
                case 'u' -> help + " \\&u\\&#RRGGBB";
                default -> help + " " + usage(entry);
            };
        }
        return I18n.format("options.angelica.texteffects.effect.tooltip", entry.id(), usage(entry));
    }

    private static String usage(Entry entry) {
        if (entry.code() != 0) return "\\&" + entry.code();
        final String alias = FontEffectFormat.aliasFor(entry.id());
        return "\\&{" + (alias.isEmpty() ? entry.id() : alias) + "}";
    }
}
