package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.api.font.FontFormatting;
import com.gtnewhorizons.angelica.api.font.GlyphEffect;
import com.gtnewhorizons.angelica.client.font.effect.BuiltinFontEffects;
import com.gtnewhorizons.angelica.client.font.effect.GlyphShader;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import it.unimi.dsi.fastutil.ints.IntList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A single catalogue for format codes, glyph callbacks and shader programs. Letter lookups on the
 * ordinary font path stay array indexed. Named effects are resolved when a layout is built.
 */
public final class FontEffectRegistry {

    private static final Logger LOGGER = LogManager.getLogger("AngelicaFontEffects");

    /** Letters with a meaning in vanilla formatting or the batched renderer's grammar. */
    private static final String RESERVED_CODES = "abcdefgklmnoqruvxz";

    private static final CustomGlyphEffect[] EFFECTS = new CustomGlyphEffect[26];
    private static volatile boolean anyRegistered = false;

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();
    private static final Entry[] CODES = new Entry[26];
    private static volatile List<Entry> entries;
    private static volatile Map<String, Entry> entryMap = Map.of();

    /**
     * The prefix can be used directly in a preview, including codes that need colour arguments.
     */
    public record Entry(String id, char code, int kind, String prefix, GlyphEffect glyph, GlyphShader shader,
                        FontEffectSetting setting) implements FontEffects.Effect {

        private Entry(String id, char code, int kind, String prefix, GlyphEffect glyph, GlyphShader shader) {
            this(id, code, kind, prefix, glyph, shader, FontEffectSetting.forId(id));
        }

        @Override
        public boolean enabled() {
            return setting.read().getAsBoolean();
        }

        public void setEnabled(boolean enabled) {
            setting.write().accept(enabled);
        }
    }

    static {
        code("rgb", 'x', FormatCodes.HEX, FontFormatting.hexColor(0x55FFDD), "rgb_colors",
            () -> AngelicaConfig.enableRGBColors, value -> AngelicaConfig.enableRGBColors = value);
        code("gradient", 'g', FormatCodes.GRADIENT, FontFormatting.gradient(0xFF76CE, 0x5DE8FF), "gradients",
            () -> AngelicaConfig.enableGradients, value -> AngelicaConfig.enableGradients = value);
        code("rainbow", 'q', FormatCodes.RAINBOW, "§q", "rainbow",
            () -> AngelicaConfig.enableRainbow, value -> AngelicaConfig.enableRainbow = value);
        code("wave", 'z', FormatCodes.WAVE, "§z", "wave_text",
            () -> AngelicaConfig.enableWaveText, value -> AngelicaConfig.enableWaveText = value);
        code("dinnerbone", 'v', FormatCodes.DINNERBONE, "§v", "dinnerbone_text",
            () -> AngelicaConfig.enableDinnerboneText, value -> AngelicaConfig.enableDinnerboneText = value);
        code("shadow", 'u', FormatCodes.SHADOW_TOGGLE, "§u", "drop_shadow",
            () -> AngelicaConfig.enableDropShadow, value -> AngelicaConfig.enableDropShadow = value);
        code("obfuscated", 'k', FormatCodes.OBFUSCATED, "§k");
        code("bold", 'l', FormatCodes.BOLD, "§l");
        code("strikethrough", 'm', FormatCodes.STRIKETHROUGH, "§m");
        code("underline", 'n', FormatCodes.UNDERLINE, "§n");
        code("italic", 'o', FormatCodes.ITALIC, "§o");
        for (String id : List.of("typewriter", "roll", "shake")) {
            add(new Entry("angelica:" + id, '\0', FormatCodes.NONE, "§{" + id + "}", null, null));
        }
        BuiltinFontEffects.register();
        entries = List.copyOf(ENTRIES.values());
        entryMap = Map.copyOf(ENTRIES);
    }

    private FontEffectRegistry() {}

    private static void code(String name, char letter, int kind, String prefix) {
        add(new Entry("angelica:" + name, letter, kind, prefix, null, null));
    }

    private static void code(String name, char letter, int kind, String prefix, String key, BooleanSupplier read, Consumer<Boolean> write) {
        final var setting = new FontEffectSetting("options.angelica.texteffects." + key, read, write);
        add(new Entry("angelica:" + name, letter, kind, prefix, null, null, setting));
    }

    public static boolean enabled(char letter) {
        final Entry entry = letter >= 'a' && letter <= 'z' ? CODES[letter - 'a'] : null;
        return entry != null && entry.enabled();
    }

    private static void add(Entry entry) {
        if (ENTRIES.putIfAbsent(entry.id, entry) != null) {
            throw new IllegalArgumentException("Font effect already registered: " + entry.id);
        }
        if (entry.code != 0) CODES[entry.code - 'a'] = entry;
        if (entries != null) {
            entries = List.copyOf(ENTRIES.values());
            entryMap = Map.copyOf(ENTRIES);
        }
    }

    /**
     * A stable snapshot in registration order, including effects from other mods.
     */
    public static List<Entry> entries() {
        return entries;
    }

    public static Entry find(String id) {
        return entryMap.get(FontEffectFormat.resolve(id));
    }

    public static int kind(char lowerCode) {
        final Entry entry = lowerCode >= 'a' && lowerCode <= 'z' ? CODES[lowerCode - 'a'] : null;
        return entry == null ? FormatCodes.NONE : entry.kind;
    }

    /**
     * Registers a glyph callback without consuming a format letter.
     */
    public static synchronized void register(String id, GlyphEffect effect) {
        if (effect == null) throw new IllegalArgumentException("Missing glyph effect");
        registerNamed(id, effect, null);
    }

    /**
     * Registers an atlas shader. Programs are compiled on first draw and released on resource reload.
     */
    public static synchronized void register(String id, GlyphShader shader) {
        if (shader == null) throw new IllegalArgumentException("Missing glyph shader");
        registerNamed(id, null, shader);
    }

    private static void registerNamed(String id, GlyphEffect effect, GlyphShader shader) {
        new FontEffectStyle(id, IntList.of(), 1);
        if (id.indexOf('+') >= 0 || !id.equals(FontEffectFormat.qualify(id))) {
            throw new IllegalArgumentException("Expected one namespaced font effect");
        }
        add(new Entry(id, '\0', FormatCodes.CUSTOM, "§{" + id + "}", effect, shader));
    }

    public static void reload() {
        GlyphLayout.clear();
        TypewriterTimeline.INSTANCE.clear();
        for (Entry entry : entries) {
            if (entry.shader != null) entry.shader.close();
        }
    }

    /**
     * Claims {@code code} (a-z, case-insensitive) for the given effect.
     *
     * @return false when the letter is reserved, already claimed, or invalid
     */
    public static synchronized boolean register(char code, CustomGlyphEffect effect) {
        final char lower = Character.toLowerCase(code);
        if (lower < 'a' || lower > 'z' || RESERVED_CODES.indexOf(lower) != -1 || effect == null) {
            LOGGER.warn("Rejected font effect registration for reserved or invalid code '{}'", code);
            return false;
        }
        if (EFFECTS[lower - 'a'] != null) {
            LOGGER.warn("Rejected font effect registration for already-claimed code '{}'", code);
            return false;
        }
        final String id = "angelica:code_" + lower;
        if (ENTRIES.containsKey(id)) return false;
        add(new Entry(id, lower, FormatCodes.CUSTOM, "§" + lower, effect, null));
        EFFECTS[lower - 'a'] = effect;
        anyRegistered = true;
        return true;
    }

    public static boolean hasAny() {
        return anyRegistered;
    }

    public static boolean isRegistered(char lowerCode) {
        return anyRegistered && lowerCode >= 'a' && lowerCode <= 'z' && EFFECTS[lowerCode - 'a'] != null;
    }

    static CustomGlyphEffect get(int bitIndex) {
        return EFFECTS[bitIndex];
    }
}
