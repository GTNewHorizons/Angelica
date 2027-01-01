package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.client.font.GlyphLayout.DrawRun;

public record GlyphSpan(DrawRun run, float x, float y, float height, float italic, double seconds,
                        int firstGlyph, float scale, float shift) {

    public FontEffectStyle style() {
        return run.style();
    }

    public float width() {
        return run.width();
    }
}
