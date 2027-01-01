package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.api.font.RollMode;
import com.gtnewhorizons.angelica.api.font.TextEntrance;
import com.gtnewhorizons.angelica.client.font.GlyphLayout.DrawRun;
import com.gtnewhorizons.angelica.client.font.GlyphLayout.Layout;
import com.gtnewhorizons.angelica.client.font.TypewriterTimeline.GlyphEntrance;
import com.gtnewhorizons.angelica.hudcaching.HUDCaching;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;

public class GlyphAnimation {

    private static final long START = System.nanoTime();
    private static final String DECODE = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ#$%&*?";

    private GlyphAnimation() {}

    public static float draw(BatchingFontRenderer font, String text, float x, float y, int color, boolean shadow, boolean unicode) {
        final Layout layout = GlyphLayout.get(font.underlying, text, unicode);
        final double seconds = HUDCaching.renderingCacheOverride ? 0 : (System.nanoTime() - START) * 1e-9;
        final var typing = HUDCaching.renderingCacheOverride ? null : TypewriterTimeline.INSTANCE.plan(font.underlying, text, layout, x, y, seconds);
        font.beginBatch();
        try {
            for (int i = 0; i < layout.runs().size(); i++) {
                final DrawRun run = layout.runs().get(i);
                final String prefix = run.formatting();
                final float left = x + run.x();
                final float top = y + run.y();
                final float italic = FormatCodes.isEnabled('o') && (prefix.contains("§o") || prefix.contains("§O")) ? font.getGlyphScaleX() : 0;
                final GlyphSpan span = new GlyphSpan(run, left, top, layout.height(), italic, seconds, run.firstGlyph(), 1, 0);
                if (typing != null && typing.roll(i) >= 0) {
                    roll(font, span, typing.roll(i), color, shadow, unicode);
                    continue;
                }
                final int count = typing == null || typing.count(i) < 0 ? run.glyphs().size() : typing.count(i);
                final GlyphEntrance[] entering = typing == null ? null : typing.entrances(i);
                final int settled = entering == null ? count : entering[0].index();
                float pen = left;
                if (settled > 0) {
                    int end = run.text().length();
                    if (settled < run.glyphs().size()) {
                        end = prefix.length();
                        for (int j = 0; j < settled; j++) end += run.glyphs().get(j).text().length();
                    }
                    String visible = run.text();
                    if (font.underlying.getBidiFlag()) {
                        // Only reorder visible glyphs. Reordering markup would corrupt names and numeric arguments.
                        final var accessor = (FontRendererAccessor) font.underlying;
                        visible = prefix + accessor.angelica$visualOrder(visible.substring(prefix.length(), end));
                        end = visible.length();
                    }
                    pen = font.drawGlyphs(left, top, color, shadow, unicode, visible, 0, end, span) - (shadow ? 1 : 0);
                }
                if (entering != null) {
                    for (GlyphEntrance entrance : entering) {
                        enter(font, span, entrance, pen, color, shadow, unicode);
                        pen += run.glyphs().get(entrance.index()).width();
                    }
                }
                if (typing != null && typing.caretRun() == i && pen + font.advance('_', false, unicode) <= x + layout.width()) {
                    font.drawGlyphs(pen, top, color, shadow, unicode, "_", 0, 1, null);
                }
            }
        } finally {
            font.endBatch();
        }
        return x + layout.width() + (shadow ? 1 : 0);
    }

    private static void enter(BatchingFontRenderer font, GlyphSpan span, GlyphEntrance entrance, float pen, int color, boolean shadow, boolean unicode) {
        final int index = entrance.index();
        final float progress = entrance.progress();
        final float remaining = 1 - progress;
        final TextEntrance kind = entrance.kind();
        final float scale = kind == TextEntrance.SLAM ? 1 + (entrance.size() - 1) * remaining * remaining * remaining : 1;
        final float dy = kind == TextEntrance.DROP ? -4 * remaining * remaining : 0;
        final float alpha = kind == TextEntrance.FADE ? progress : kind == TextEntrance.SLAM ? Math.min(1, 3 * progress) : 1;
        String glyph = span.run().glyphs().get(index).text();
        if (kind == TextEntrance.DECODE && progress < 0.75f && !glyph.isBlank()) {
            final int step = (int) (span.seconds() * 20) + index * 13;
            glyph = String.valueOf(DECODE.charAt(Math.floorMod(step, DECODE.length())));
        }
        drawOne(font, span, glyph, index, pen, dy, 0, scale, alpha, color, shadow, unicode);
    }

    private static void roll(BatchingFontRenderer font, GlyphSpan span, float progress, int color, boolean shadow, boolean unicode) {
        final var roll = span.style().roll();
        final boolean jump = roll.mode() == RollMode.JUMP || roll.mode() == RollMode.AUTO && !span.run().shaders().isEmpty();
        final var frame = NumberRoll.frame(span.run().glyphs(), progress, roll.seconds(), jump, roll.slot(), roll.blur());
        int index = -1;
        float previous = Float.NaN;
        for (var layer : frame.layers()) {
            if (layer.x() != previous) index++;
            previous = layer.x();
            final float alpha = roll.mode() == RollMode.FADE ? layer.alpha() * (1 - Math.abs(layer.shift())) : layer.alpha();
            drawOne(font, span, layer.text(), index, span.x() + layer.x(), 0, layer.shift(), 1, alpha, color, shadow, unicode);
        }
    }

    private static void drawOne(BatchingFontRenderer font, GlyphSpan span, String glyph, int index, float x, float dy, float shift,
                                float scale, float alpha, int color, boolean shadow, boolean unicode) {
        if (alpha <= 0 || Math.abs(shift) >= 1 || glyph.isEmpty()) return;
        final String text = span.run().formatting() + glyph;
        final int argb = (Math.round((color >>> 24) * alpha) << 24) | (color & 0xFFFFFF);
        final var single = new GlyphSpan(span.run(), span.x(), span.y(), span.height(), span.italic(), span.seconds(), span.firstGlyph() + index, scale, shift);
        font.drawGlyphs(x, span.y() + dy, argb, shadow, unicode, text, 0, text.length(), single);
    }
}
