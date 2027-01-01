package com.gtnewhorizons.angelica.api.font;

/**
 * A client-side effect applied before Angelica emits the shadow and bold copies of a glyph.
 */
@FunctionalInterface
public interface GlyphEffect {

    /**
     * The index starts at one and counts spaces, like the original letter callbacks. Callbacks run
     * in declaration order and see the previous callback's edits. Do not keep the reusable glyph.
     */
    void apply(char character, int index, Glyph glyph);

    /**
     * Reusable per-glyph state passed to callbacks. Offsets are in text pixels; colors use ARGB with zero meaning no
     * background.
     */
    public class Glyph {
        public final FontEffectStyle style;
        public final double seconds;
        public int color;
        public int shadowColor;
        public int background;
        public float offsetX;
        public float offsetY;

        public Glyph(FontEffectStyle style, double seconds) {
            this.style = style;
            this.seconds = seconds;
        }

        public void reset(int color, int shadowColor) {
            this.color = color;
            this.shadowColor = shadowColor;
            background = 0;
            offsetX = offsetY = 0;
        }
    }
}
