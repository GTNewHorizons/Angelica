#version 330 core
#include "common.glsl"

// Rates are per second; hold, hide and sweep durations are in seconds. Zero hold keeps the line in runes.
uniform float flipRate;
uniform float holdSeconds;
uniform float hideSeconds;
uniform float sweepSeconds;
// Shard count and probability of returning briefly to runes.
uniform float shardCount;
uniform float flickChance;
const float FADE_IN_SECONDS = 0.25;
const float FADE_OUT_SECONDS = 0.6;

// Seeded rune strokes connect nodes on a 3-by-4 lattice.
float rune(vec2 local, float seed) {
    float best = 99.0;
    int strokes = 0;
    for (int row = 0; row < 4; row++) {
        for (int column = 0; column < 3; column++) {
            vec2 node = vec2(float(column) * 2.0 - 2.0, float(row) * 2.0 + 1.0);
            float id = float(row * 3 + column);
            if (column < 2 && hash(vec2(seed, id * 4.0)) < 0.3) {
                best = min(best, segmentDistance(local, node, node + vec2(2.0, 0.0)));
                strokes++;
            }
            if (row < 3 && hash(vec2(seed, id * 4.0 + 1.0)) < 0.38) {
                best = min(best, segmentDistance(local, node, node + vec2(0.0, 2.0)));
                strokes++;
            }
            if (row < 3 && column < 2 && hash(vec2(seed, id * 4.0 + 2.0)) < 0.14) {
                best = min(best, segmentDistance(local, node, node + vec2(2.0, 2.0)));
                strokes++;
            }
            if (row < 3 && column > 0 && hash(vec2(seed, id * 4.0 + 3.0)) < 0.14) {
                best = min(best, segmentDistance(local, node, node + vec2(-2.0, 2.0)));
                strokes++;
            }
        }
    }
    // Sparse runes retain a vertical spine.
    if (strokes < 3) best = min(best, segmentDistance(local, vec2(0.0, 1.0), vec2(0.0, 7.0)));
    return best;
}

float motes(vec2 point, float unit) {
    float light = 0.0;
    float count = min(24.0, max(3.0, textSize.x / unit / 7.0));
    for (int i = 0; i < 24; i++) {
        float seed = float(i);
        if (seed >= count) break;
        float age = fract(time * 0.35 + hash(vec2(seed, 7.0)));
        vec2 center = vec2(hash(vec2(seed, 8.0)) * textSize.x + sin(time * 1.7 + seed * 2.3) * unit,
            textSize.y * (0.9 - age * 1.4));
        float spark = 1.0 - smoothstep(0.0, 0.9 * unit, length(point - center));
        light = max(light, spark * sin(age * 3.141592654));
    }
    return light;
}

void shadeGlyph() {
    vec2 point = position();
    float unit = textSize.y / 9.0;
    float center = glyphCenterX();
    float written = step(0.75, glyphKind);
    float kept = 1.0 - written;
    float stretch = clamp(glyphBox.z / 6.0, 0.5, 1.5);
    // Stagger rune changes across glyphs and flare at each change.
    float clock = time * flipRate + hash(vec2(center, 1.0)) * 5.0;
    float flare = flipRate > 0.0 ? 1.0 - fract(clock) : 0.0;
    // Sample rune strokes on the font's half-pixel grid.
    vec2 snapped = snapToHalfPixel(point);
    float runeDistance = written > 0.0
        ? rune((snapped - vec2(center, 0.0)) / unit / vec2(stretch, 1.0), center * 13.0 + floor(clock) * 7.0) : 99.0;
    float runeInk = step(runeDistance, 0.5) * written;
    // Normalize the sweep by line width to keep differently sized lines on the same cycle.
    float sweep = sweepSeconds;
    float lead = clamp(center / max(textSize.x, unit), 0.0, 1.0) * sweep;
    float cycle = sweep + FADE_IN_SECONDS + holdSeconds + sweep + FADE_OUT_SECONDS + hideSeconds;
    float passed = mod(time, cycle);
    float leave = sweep + FADE_IN_SECONDS + holdSeconds + lead;
    float reach = holdSeconds <= 0.0 ? 0.0
        : min(smoothstep(lead, lead + FADE_IN_SECONDS, passed), 1.0 - smoothstep(leave, leave + FADE_OUT_SECONDS, passed));
    // Grain selects which pixels have changed from rune to text.
    float grain = hash(floor((point + padding) / unit * 2.0) + vec2(center, 3.0));
    float shown = step(grain, reach);
    // Fully revealed glyphs can briefly return to runes.
    float window = time / 0.6 + hash(vec2(center, 60.0));
    shown *= 1.0 - step(0.999, reach) * step(hash(vec2(center * 7.0, floor(window))), flickChance) * step(fract(window), 0.25);
    float text = coverage(point);
    // Glitter stays on strokes undergoing the transition.
    float spark = (1.0 - smoothstep(0.0, 0.1, abs(reach - grain))) * max(text, runeInk) * step(0.02, reach)
        * step(reach, 0.98);
    float ink = mix(max(runeInk, text * kept), text, shown);
    if (shadowPass) {
        float alpha = ink * opacity * 0.65;
        if (alpha <= 0.001) discard;
        fragColor = vec4(vec3(0.035), alpha);
        return;
    }
    vec3 light = paletteCount > 2 ? palette[2] : vec3(1.0);
    vec3 runeColor = mix(palette[0], palette[1], 0.5 + 0.5 * sin(time * 2.0 + center * 0.15));
    runeColor = mix(runeColor, light, 0.4 * flare * flare * flare);
    vec3 inkColor = mix(runeColor, light, shown);
    float halo = (1.0 - smoothstep(0.6, 2.4, runeDistance)) * written * (1.0 - shown) * (0.35 + 0.2 * flare);
    float textOutline = outline(point, unit) * 0.35;
    halo = max(halo, textOutline * kept * (1.0 - shown));
    halo = max(halo, textOutline * reach);
    halo = max(halo, motes(point, unit) * 0.8);
    halo *= 1.0 - ink;
    vec3 color = mix(palette[1], inkColor, ink);
    // Rune shards rise and fade during the reveal.
    float age = passed - lead;
    float shards = 0.0;
    if (holdSeconds > 0.0 && age > 0.0 && age < 0.9) {
        for (int i = 0; i < 8; i++) {
            float k = float(i);
            if (k >= shardCount) break;
            vec2 from = vec2(center + (hash(vec2(center, k + 20.0)) - 0.5) * 6.0 * unit,
                textSize.y * (0.3 + 0.5 * hash(vec2(center, k + 30.0))));
            vec2 at = from + vec2((hash(vec2(center, k + 40.0)) - 0.5) * 4.0 * unit,
                -age * (8.0 + 6.0 * hash(vec2(center, k + 50.0))) * unit);
            shards = max(shards, (1.0 - smoothstep(0.0, 0.9 * unit, length(point - at))) * (1.0 - age / 0.9));
        }
    }
    color = mix(color, light, shards);
    outputColor(mix(color, light, spark), max(max(max(ink, halo), spark), shards));
}
