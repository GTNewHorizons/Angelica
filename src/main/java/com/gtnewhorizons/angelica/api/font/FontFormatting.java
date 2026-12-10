package com.gtnewhorizons.angelica.api.font;

import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import com.gtnewhorizons.angelica.config.AngelicaConfig;

import static com.gtnewhorizons.angelica.client.font.ColorCodeUtils.FORMATTING_CHAR;
import static com.gtnewhorizons.angelica.client.font.ColorCodeUtils.SECTION_X_LENGTH;

/**
 * The {@code §} format codes Angelica's font renderer draws on top of vanilla's, like hex colors and gradients.
 */
public final class FontFormatting {

    private static final String VANILLA_CODES = "0123456789abcdefklmnor";

    private FontFormatting() {}

    /**
     * Whether the code after a {@code §} is drawn right now. Follows the font settings, so check it each time
     * instead of keeping the answer.
     */
    public static boolean isSupported(char code) {
        final char lower = Character.toLowerCase(code);
        if (VANILLA_CODES.indexOf(lower) != -1) return true;
        if (!AngelicaConfig.enableFontRenderer) return false;
        return switch (lower) {
            case 'x' -> AngelicaConfig.enableRGBColors;
            case 'g' -> AngelicaConfig.enableGradients;
            case 'q' -> AngelicaConfig.enableRainbow;
            case 'z' -> AngelicaConfig.enableWaveText;
            case 'v' -> AngelicaConfig.enableDinnerboneText;
            case 'u' -> AngelicaConfig.enableDropShadow;
            default -> FontEffectRegistry.isRegistered(lower);
        };
    }

    /** An RGB color, like {@code §x§f§f§8§8§0§0} for 0xFF8800. Drawn while {@code isSupported('x')}. */
    public static String hexColor(int rgb) {
        final StringBuilder code = new StringBuilder(SECTION_X_LENGTH).append(FORMATTING_CHAR).append('x');
        for (int shift = 20; shift >= 0; shift -= 4) {
            code.append(FORMATTING_CHAR).append(Character.forDigit((rgb >> shift) & 0xF, 16));
        }
        return code.toString();
    }

    /** The text after it fades from one RGB color to the other. Drawn while {@code isSupported('g')}. */
    public static String gradient(int fromRgb, int toRgb) {
        return FORMATTING_CHAR + "g" + hexColor(fromRgb) + hexColor(toRgb);
    }
}
