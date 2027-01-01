package com.gtnewhorizons.angelica.api.font;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.api.font.FontEffectStyle.Typewriter;
import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.FontEffectParser;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import com.gtnewhorizons.angelica.client.font.GlyphLayout;
import com.gtnewhorizons.angelica.client.font.effect.GlyphShader;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.util.ResourceLocation;

import java.util.List;
import java.util.Objects;

/**
 * Formatting helpers, presets, and client registration for Angelica's batched font renderer.
 */
public class FontEffects {

    private FontEffects() {}

    /**
     * Describes a registered effect without exposing its rendering implementation.
     */
    public interface Effect {
        String id();
        char code();
        String prefix();
        boolean enabled();
    }

    /**
     * Returns a snapshot of registered effects in registration order. A zero code denotes an effect with no
     * single-letter form.
     */
    public static List<? extends Effect> entries() {
        return FontEffectRegistry.entries();
    }

    /**
     * Registers a namespaced glyph callback during client initialization.
     */
    public static void register(String id, GlyphEffect effect) {
        FontEffectRegistry.register(id, effect);
    }

    /**
     * Registers a fragment shader effect. The fragment path is relative to the resource domain's shaders directory.
     */
    public static void registerShader(String id, ResourceLocation fragment, int... colors) {
        FontEffectRegistry.register(id, new GlyphShader(fragment, colors));
    }

    /**
     * Adds a short spelling for an effect, such as {@code nf} for {@code angelica:neon_flicker}.
     */
    public static void registerAlias(String alias, String id) {
        FontEffectFormat.registerAlias(alias, id);
        GlyphLayout.clear();
    }

    /**
     * Declares numeric parameters accepted in this effect's inline header.
     */
    public static void registerOptions(String id, FontEffectOption... options) {
        FontEffectFormat.registerOptions(id, options);
        GlyphLayout.clear();
    }

    /**
     * Combines effect names or aliases in draw order, for example {@code inline("wave", "nf")}.
     */
    public static String inline(String... names) {
        return FontEffectFormat.INLINE_OPEN + String.join("+", names) + "}";
    }

    public static final FontEffectStyle INFERNUM_RED_RARITY = preset("infernum_red_rarity");
    public static final FontEffectStyle GENESIS_COMPONENT_RARITY_SHADER = preset("genesis_component_rarity_shader");
    public static final FontEffectStyle PULSE_CIRCLE = preset("pulse_circle");
    public static final FontEffectStyle NAMELESS_BOSS_BAR_SHADER = preset("nameless_boss_bar_shader");
    public static final FontEffectStyle PULSE_UPWARDS = preset("pulse_upwards");
    public static final FontEffectStyle CALAMITY_RED = preset("calamity_red");
    public static final FontEffectStyle EXOTIC_RAINBOW = preset("exotic_rainbow");
    public static final FontEffectStyle SUPERBOSS_RARITY = preset("superboss_rarity");
    public static final FontEffectStyle INFERNUM_SPARK_RARITY = preset("infernum_spark_rarity");
    public static final FontEffectStyle INFERNUM_CYAN_SPARK = preset("infernum_cyan_spark");
    public static final FontEffectStyle BURNISHED_AURIC = preset("burnished_auric");
    public static final FontEffectStyle EVERCOLD_CYAN = preset("evercold_cyan");
    public static final FontEffectStyle STARSILVER_RARITY = preset("starsilver_rarity");
    public static final FontEffectStyle NEBULA_RIFT = preset("nebula_rift");
    public static final FontEffectStyle PRISMATIC_SCAN = preset("prismatic_scan");
    public static final FontEffectStyle QUANTUM_GLITCH = preset("quantum_glitch");
    public static final FontEffectStyle MOLTEN_CORE = preset("molten_core");
    public static final FontEffectStyle PIXEL_REASSEMBLY = preset("pixel_reassembly");
    public static final FontEffectStyle REFRACTED_PRISM = preset("refracted_prism");
    public static final FontEffectStyle RUNE_ETCHING = preset("rune_etching");
    public static final FontEffectStyle CIRCUIT_AWAKENING = preset("circuit_awakening");
    public static final FontEffectStyle GHOST_ECHO = preset("ghost_echo");
    public static final FontEffectStyle PAPER_FOLD = preset("paper_fold");
    public static final FontEffectStyle FROST_CRYSTAL = preset("frost_crystal");
    /**
     * A glowing tube sign: the whole sign dips every few seconds and random glyphs sputter; see {@code withFault}.
     */
    public static final FontEffectStyle NEON_FLICKER = preset(FontEffectFormat.NEON_FLICKER);
    /**
     * Text written in shifting runes; a wave reads it to plain text and back. Options: {@code hold}, {@code hide},
     * {@code sweep} (seconds), {@code flip} (rune changes per second), {@code shards} and {@code flick} (percent).
     */
    public static final FontEffectStyle ARCANE_CIPHER = preset(FontEffectFormat.ARCANE_CIPHER);
    /**
     * An unseen black hole crosses the line and back every eight seconds, bending the text around it.
     */
    public static final FontEffectStyle GRAVITY_LENS = preset(FontEffectFormat.GRAVITY_LENS);
    /**
     * Glowing molten metal: beads swell under the strokes, snap off with sparks and cool to a crust as they fall.
     */
    public static final FontEffectStyle MELTING = preset(FontEffectFormat.MELTING);
    /**
     * Every six seconds stars light up on the strokes and lines join them into a new constellation.
     */
    public static final FontEffectStyle CONSTELLATION = preset(FontEffectFormat.CONSTELLATION);
    /**
     * Pitted dark strokes with writhing tendrils, crossed by flux waves and torn by rifts; four colors.
     */
    public static final FontEffectStyle CORRUPTION = preset(FontEffectFormat.CORRUPTION);
    /**
     * Plain text typed one glyph at a time; other effects type the same way through {@code withTyping}.
     */
    public static final FontEffectStyle TYPEWRITER = preset(FontEffectFormat.TYPEWRITER).withTyping(FontEffectFormat.DEFAULT_TYPING_RATE);
    /**
     * Plain text whose numbers count up when they appear; any effect rolls the same way through {@code withRoll}.
     */
    public static final FontEffectStyle ROLL = preset(FontEffectFormat.ROLL).withRoll(FontEffectFormat.DEFAULT_ROLL_SECONDS);
    /**
     * Plain text that trembles; any effect trembles the same way through {@code withShake}.
     */
    public static final FontEffectStyle SHAKE = preset(FontEffectFormat.SHAKE).withShake(FontEffectFormat.DEFAULT_SHAKE);

    private static FontEffectStyle preset(String name) {
        return new FontEffectStyle(AngelicaMod.MOD_ID + ":" + name, IntList.of(), 1);
    }

    /**
     * Opens an inline effect until the next declaration or {@code §r}. Native color codes replace its palette;
     * native style codes retain their usual meaning. The same codes also accept an ampersand prefix. Example:
     * {@code §{pulse_upwards;colors=#FFD700;speed=1.2}§oText§r}. Compact input accepts aliases such as
     * {@code &{pu}}, {@code &{ba;#fc0;2}}, and the parameter names {@code c} and {@code s}. Every other parameter is
     * named and every time is in seconds: {@code t=20} types the span at twenty glyphs per second,
     * {@code r=decode:0.6} gives each typed glyph an entrance, {@code roll=2.5:jump} counts its numbers up and
     * {@code shake=2:sync} makes it tremble. {@code &{tw;t=24}}, {@code &{roll=1.5}} and {@code &{shake}} do the same
     * for plain text.
     */
    public static String format(FontEffectStyle style) {
        Objects.requireNonNull(style, "style");
        String id = style.rendererId();
        String namespace = AngelicaMod.MOD_ID + ":";
        if (id.startsWith(namespace)) id = id.substring(namespace.length());
        StringBuilder result = new StringBuilder(FontEffectFormat.INLINE_OPEN).append(id);
        if (!style.colors().isEmpty()) {
            result.append(";colors=");
            for (int i = 0; i < style.colors().size(); i++) {
                if (i > 0) result.append(',');
                String hex = Integer.toHexString(style.colors().getInt(i));
                result.append('#').append("000000", 0, 6 - hex.length()).append(hex);
            }
        }
        if (style.speed() != 1) result.append(";speed=").append(style.speed());
        Typewriter typewriter = style.typewriter();
        if (typewriter.rate() != 0) result.append(";type=").append(typewriter.rate());
        appendNamed(result, ";r=", FontEffectFormat.entranceValue(typewriter));
        appendNamed(result, ";roll=", FontEffectFormat.rollValue(style.roll()));
        appendNamed(result, ";" + FontEffectFormat.BLUR_PARAMETER + "=",
            style.roll().blur() == FontEffectStyle.DEFAULT_ROLL_BLUR ? ""
                    : String.valueOf(style.roll().blur()));
        appendNamed(result, ";shake=", FontEffectFormat.shakeValue(style.shake()));
        if (!style.options().isEmpty())
            result.append(';').append(FontEffectFormat.optionsValue(style, ";"));
        return result.append('}').toString();
    }

    private static void appendNamed(StringBuilder result, String name, String value) {
        if (!value.isEmpty()) result.append(name).append(value);
    }

    public static String apply(String text, FontEffectStyle style) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(style, "style");
        return text.isEmpty() ? text : opening(style) + text + FontEffectParser.CLOSE;
    }

    public static String opening(FontEffectStyle style) {
        StringBuilder result = new StringBuilder(FontEffectParser.OPEN).append(style.rendererId()).append(';').append(style.speed()).append(';');
        for (int i = 0; i < style.colors().size(); i++) {
            if (i > 0) result.append(',');
            result.append(
                Integer.toHexString(style.colors().getInt(i)));
        }
        Typewriter typewriter = style.typewriter();
        String[] fields = { String.valueOf(typewriter.rate()), FontEffectFormat.entranceValue(typewriter),
            FontEffectFormat.rollValue(style.roll()) + FontEffectFormat.blurWord(style.roll()),
            FontEffectFormat.shakeValue(style.shake()), FontEffectFormat.optionsValue(style, ",") };
        int used = fields.length;
        while (used > 1 && fields[used - 1].isEmpty()) used--;
        if (used == 1 && typewriter.rate() == 0) used = 0;
        for (int i = 0; i < used; i++) result.append(';').append(fields[i]);
        return result.append(FontEffectParser.END).toString();
    }

    /**
     * Holds a typewriter for {@code seconds} (at most {@link FontEffectFormat#MAX_PAUSE_SECONDS}) before the next
     * glyph.
     * The marker changes no style and is written {@code &{p;0.8}} in typed text; {@code &{p}} holds half a second.
     */
    public static String pause(float seconds) {
        return FontEffectFormat.pauseMarker(seconds);
    }

    public static String escapeLiteral(String text) {
        return Objects.requireNonNull(text, "text").replace("\u2063", "\u2063\u2063");
    }

    public static String plainText(String text) {
        return FontEffectParser.parse(text).plainText();
    }
}
