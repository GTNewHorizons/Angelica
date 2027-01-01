package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizon.gtnhlib.util.font.FontRendering;
import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.api.font.FontEffectStyle.Roll;
import com.gtnewhorizons.angelica.api.font.FontEffectStyle.Shake;
import com.gtnewhorizons.angelica.api.font.FontEffectStyle.Typewriter;
import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.api.font.GlyphEffect;
import com.gtnewhorizons.angelica.client.font.FontEffectParser.Cursor;
import com.gtnewhorizons.angelica.client.font.FontEffectParser.Token;
import com.gtnewhorizons.angelica.client.font.effect.GlyphShader;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.gui.FontRenderer;

import java.util.List;
import java.util.Objects;

/**
 * Measured glyphs retain source indices for editing and share a resolved effect stack for drawing.
 */
public class GlyphLayout {

    private GlyphLayout() {}

    private static final Object2ObjectLinkedOpenHashMap<Key, Layout> LAYOUTS = new Object2ObjectLinkedOpenHashMap<>();

    private record Key(FontRenderer font, String text, boolean unicode, int height, GlyphSettings settings,
                       boolean defaults, boolean ampersands, int registrations) {}

    public static boolean handles(String text) {
        if (text == null) return false;
        if (FontEffectParser.containsMarkers(text)) return !ColorCodeUtils.isConversionSuppressed();
        // GTNHLib otherwise counts bold spacing even when the letter is disabled.
        return AngelicaConfig.disabledFontEffects.length != 0 && !FormatCodes.isEnabled('l')
            && (text.contains("§l") || text.contains("§L") || AngelicaConfig.enableAmpersandConversion && (text.contains("&l") || text.contains("&L")));
    }

    public static String marked(CharSequence text, int start, int end) {
        if (!FontEffectParser.containsMarkers(text, start, end) || ColorCodeUtils.isConversionSuppressed()) return null;
        return text.subSequence(start, end).toString();
    }

    public static void clear() {
        LAYOUTS.clear();
    }

    public static Layout get(FontRenderer font, String text) {
        return get(font, text, font.getUnicodeFlag());
    }

    public static Layout get(FontRenderer font, String text, boolean unicode) {
        // Worker threads can have a different set of font providers from the render thread.
        if (!GLStateManager.isMainThread()) return create(font, text, unicode);
        final Key key = new Key(font, text, unicode, font.FONT_HEIGHT, GlyphSettings.current(), batcher(font).forceDefaults(),
            AngelicaConfig.enableAmpersandConversion, FontEffectRegistry.entries().size());
        Layout layout = LAYOUTS.getAndMoveToLast(key);
        if (layout == null) {
            layout = create(font, text, unicode);
            if (text.length() < 16384) {
                LAYOUTS.putAndMoveToLast(key, layout);
                if (LAYOUTS.size() > 256) LAYOUTS.removeFirst();
            }
        }
        return layout;
    }

    private static BatchingFontRenderer batcher(FontRenderer font) {
        return ((FontRendererAccessor) font).angelica$getBatcher();
    }

    private static Layout create(FontRenderer font, String text, boolean unicode) {
        final BatchingFontRenderer parameters = batcher(font);
        List<Glyph> glyphs = new ObjectArrayList<>();
        float lineWidth = 0;
        float width = 0;
        int lines = 1;
        boolean animated = false;
        final boolean boldEnabled = FormatCodes.isEnabled('l');
        final boolean typing = FontEffectSetting.isEnabled("angelica:typewriter");
        final boolean rolling = FontEffectSetting.isEnabled("angelica:roll");
        final boolean shaking = FontEffectSetting.isEnabled("angelica:shake");
        FontEffectStyle declared = null;
        FontEffectStyle style = null;
        Cursor cursor = cursor(text);
        for (Token token; (token = cursor.next()) != null;) {
            if (token.formattingCode()) continue;
            if (declared != token.style()) {
                declared = token.style();
                style = declared;
                if (style != null) {
                    if (!typing && style.typewriter().rate() > 0) style = style.withTypewriter(Typewriter.NONE);
                    if (!rolling && style.roll().seconds() > 0) style = style.withRoll(Roll.NONE);
                    if (!shaking && style.shake().pixels() > 0) style = style.withShake(Shake.NONE);
                }
            }
            final float pause = typing ? token.pause() : 0;
            animated |= pause > 0 || style != null && (style.typewriter().rate() > 0 || style.roll().seconds() > 0);
            String visible = token.text();
            String formatting = token.formatting();
            boolean bold = boldEnabled && (formatting.contains("§l") || formatting.contains("§L"));
            final boolean newline = visible.equals("\n");
            final float glyphWidth = newline ? 0 : parameters.layoutAdvance(visible, bold, unicode);
            if (newline) {
                width = Math.max(width, lineWidth);
                lineWidth = 0;
                lines++;
            } else {
                lineWidth += glyphWidth;
            }
            glyphs.add(new Glyph(visible, formatting, style, glyphWidth, token.start(), token.end(), pause));
        }
        return new Layout(List.copyOf(glyphs), Math.max(width, lineWidth), fontHeight(font), lines, animated);
    }

    public static float fontHeight(FontRenderer font) {
        return Math.max(1, font.FONT_HEIGHT * batcher(font).getGlyphScaleY());
    }

    private static Cursor cursor(String text) {
        return new Cursor(text, FontRendering::preprocessText, FontRendering.hexColorResetsStyles(), identifier -> FontEffectRegistry.find(identifier) != null);
    }

    public static String continuation(String text) {
        Cursor cursor = cursor(text);
        while (cursor.next() != null) {
            // Consume the prefix to recover both native formatting and nested effect scopes.
        }
        return cursor.continuation();
    }

    /**
     * Returns a source index rather than the length of re-encoded visible text.
     */
    public static int sizeToWidth(FontRenderer font, String text, int width) {
        Layout layout = GlyphLayout.get(font, text);
        float used = 0;
        int lastSpace = -1;
        for (Glyph glyph : layout.glyphs()) {
            if (glyph.text().equals("\n")) return glyph.sourceStart();
            if (glyph.text().equals(" ")) lastSpace = glyph.sourceStart();
            used += glyph.width();
            if (Math.ceil(used) > Math.max(0, width)) return lastSpace >= 0 ? lastSpace : glyph.sourceStart();
        }
        return text.length();
    }

    public static int lastSpace(String text) {
        Cursor cursor = cursor(text);
        int last = -1;
        for (Token token; (token = cursor.next()) != null;) {
            if (!token.formattingCode() && token.text().equals(" ")) last = token.start();
        }
        return last;
    }

    public static String trim(FontRenderer font, String text, int width, boolean reverse) {
        if (width <= 0) return "";
        Layout layout = GlyphLayout.get(font, text);
        List<Glyph> glyphs = layout.glyphs();
        int start = reverse ? glyphs.size() : 0;
        int end = start;
        float used = 0;
        while (reverse ? start > 0 : end < glyphs.size()) {
            Glyph glyph = glyphs.get(reverse ? start - 1 : end);
            if (glyph.text().equals("\n")) break;
            float next = used + glyph.width();
            if (Math.ceil(next) > width) break;
            used = next;
            if (reverse) start--;
            else end++;
        }
        if (reverse) {
            if (start == end) return "";
            return text.substring(start == 0 ? 0 : glyphs.get(start - 1).sourceEnd());
        }
        // Chat and text fields use this length to slice the original source.
        return text.substring(0, end < glyphs.size() ? glyphs.get(end).sourceStart() : text.length());
    }

    public static List<String> wrap(FontRenderer font, String text, int width) {
        Layout layout = GlyphLayout.get(font, text);
        List<Glyph> glyphs = layout.glyphs();
        List<String> lines = new ObjectArrayList<>();
        int start = 0;
        while (start < glyphs.size()) {
            int end = start;
            int lastSpace = -1;
            float used = 0;
            while (end < glyphs.size()) {
                Glyph glyph = glyphs.get(end);
                if (glyph.text().equals("\n")) break;
                float next = used + glyph.width();
                if (Math.ceil(next) > Math.max(0, width) && end > start) break;
                if (glyph.text().equals(" ")) lastSpace = end;
                used = next;
                end++;
            }
            int next = end;
            if (end < glyphs.size()) {
                if (glyphs.get(end).text().equals("\n")) next++;
                else if (lastSpace >= start) {
                    end = lastSpace;
                    next = lastSpace + 1;
                }
            }
            lines.add(encode(glyphs, start, end));
            start = next;
        }
        if (glyphs.isEmpty() || glyphs.get(glyphs.size() - 1).text().equals("\n")) lines.add("");
        return lines;
    }

    public static String encode(List<Glyph> glyphs, int start, int end) {
        StringBuilder result = new StringBuilder();
        FontEffectStyle active = null;
        String formatting = null;
        for (int i = start; i < end; i++) {
            Glyph glyph = glyphs.get(i);
            boolean formattingChanged = !Objects.equals(formatting, glyph.formatting());
            if (!Objects.equals(active, glyph.style()) || formattingChanged) {
                if (active != null) result.append(FontEffectParser.CLOSE);
                active = null;
            }
            if (formattingChanged) {
                if (formatting != null) result.append('\u00a7').append('r');
                formatting = glyph.formatting();
                result.append(formatting);
            }
            if (!Objects.equals(active, glyph.style())) {
                active = glyph.style();
                if (active != null) result.append(FontEffects.opening(active));
            }
            result.append(
                glyph.pause() > 0 ? FontEffectFormat.pauseMarker(glyph.pause())
                    : FontEffects.escapeLiteral(glyph.text()));
        }
        if (active != null) result.append(FontEffectParser.CLOSE);
        return result.toString();
    }

    private static List<DrawRun> prepareRuns(List<Glyph> glyphs, float height) {
        List<DrawRun> runs = new ObjectArrayList<>();
        float x = 0;
        float y = 0;
        for (int start = 0; start < glyphs.size();) {
            Glyph first = glyphs.get(start);
            if (first.text().equals("\n")) {
                x = 0;
                y += height;
                start++;
                continue;
            }
            int end = start;
            float width = 0;
            StringBuilder text = new StringBuilder(first.formatting());
            while (end < glyphs.size()) {
                Glyph glyph = glyphs.get(end);
                if (glyph.text().equals("\n") || !Objects.equals(glyph.style(), first.style())
                    || !glyph.formatting().equals(first.formatting()))
                    break;
                width += glyph.width();
                text.append(glyph.text());
                end++;
            }
            runs.add(DrawRun.create(text.toString(), first.style(), x, y, width, start, glyphs.subList(start, end)));
            x += width;
            start = end;
        }
        return List.copyOf(runs);
    }

    public record Glyph(String text, String formatting, FontEffectStyle style, float width, int sourceStart,
        int sourceEnd, float pause) {

        public Glyph(String text, String formatting, FontEffectStyle style, float width, int sourceStart,
            int sourceEnd) {
            this(text, formatting, style, width, sourceStart, sourceEnd, 0);
        }

        public Glyph(String text, String formatting, FontEffectStyle style, float width) {
            this(text, formatting, style, width, -1, -1);
        }
    }

    /**
     * Resolved once per layout. The hot glyph loop never looks up an effect by name.
     */
    public record DrawRun(String text, FontEffectStyle style, float x, float y, float width, int firstGlyph, List<Glyph> glyphs,
                          List<GlyphEffect> callbacks, List<GlyphShader> shaders) {

        private static DrawRun create(String text, FontEffectStyle style, float x, float y, float width, int firstGlyph, List<Glyph> glyphs) {
            if (style == null) return new DrawRun(text, null, x, y, width, firstGlyph, glyphs, List.of(), List.of());
            final var callbacks = new ObjectArrayList<GlyphEffect>();
            final var shaders = new ObjectArrayList<GlyphShader>();
            for (String id : style.rendererId().split("[+]")) {
                final var entry = FontEffectRegistry.find(id);
                if (entry == null || entry.code() != 0 || !entry.enabled()) continue;
                if (entry.glyph() != null) callbacks.add(entry.glyph());
                if (entry.shader() != null) shaders.add(entry.shader());
            }
            return new DrawRun(text, style, x, y, width, firstGlyph, glyphs, List.copyOf(callbacks), List.copyOf(shaders));
        }

        public String formatting() {
            return glyphs.get(0).formatting();
        }
    }

    public record Layout(List<Glyph> glyphs, float width, float height, int lines, boolean animated, List<DrawRun> runs) {

        public Layout(List<Glyph> glyphs, float width, float height, int lines, boolean animated) {
            this(glyphs, width, height, lines, animated, prepareRuns(glyphs, height));
        }
    }
}
