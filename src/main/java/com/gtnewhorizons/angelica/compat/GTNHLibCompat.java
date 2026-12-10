package com.gtnewhorizons.angelica.compat;

import java.util.function.Function;

import com.gtnewhorizon.gtnhlib.util.font.FontRendering;
import com.gtnewhorizons.angelica.client.font.ColorCodeUtils;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import com.gtnewhorizons.angelica.config.AngelicaConfig;

public class GTNHLibCompat {

    public static final boolean HAS_TEXT_PREPROCESSOR;

    private static final String VANILLA_FORMAT_CODES = "0123456789abcdefklmnor";

    static {
        boolean found = false;
        try {
            FontRendering.class.getMethod("setTextPreprocessor", Function.class);
            found = true;
        } catch (NoSuchMethodException ignored) {}
        HAS_TEXT_PREPROCESSOR = found;
    }

    /** Only call when {@link #HAS_TEXT_PREPROCESSOR} is true. */
    public static void registerPreprocessor() {
        FontRendering.setTextPreprocessor(new FontRendering.TextPreprocessor() {

            @Override
            public String apply(String text) {
                return AngelicaConfig.enableAmpersandConversion
                        ? ColorCodeUtils.convertAmpersandToSectionX(text)
                        : text;
            }

            @Override
            public boolean handlesAmpCodes() {
                return AngelicaConfig.enableAmpersandConversion && !ColorCodeUtils.isConversionSuppressed();
            }

            //Only newer GTNHLib has this method, older versions never call it
            public boolean supportsFormatCode(char code) {
                final char lower = Character.toLowerCase(code);
                return switch (lower) {
                    case 'x' -> AngelicaConfig.enableRGBColors;
                    case 'g' -> AngelicaConfig.enableGradients;
                    case 'q' -> AngelicaConfig.enableRainbow;
                    case 'z' -> AngelicaConfig.enableWaveText;
                    case 'v' -> AngelicaConfig.enableDinnerboneText;
                    case 'u' -> AngelicaConfig.enableDropShadow;
                    default -> VANILLA_FORMAT_CODES.indexOf(lower) != -1 || FontEffectRegistry.isRegistered(lower);
                };
            }
        });
    }
}
