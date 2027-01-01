uniform sampler2D glyphAtlas;
uniform vec2 textSize;
uniform vec2 textOrigin;
uniform float padding;
uniform float time;
uniform int paletteCount;
uniform bool paletteOverridden;
uniform vec3 palette[8];
uniform float weight;
uniform float italic;
uniform int aaMode;
uniform float strength;
uniform float fontBrightness;

in vec2 glyphPoint;
flat in vec4 glyphBox;
flat in vec4 glyphUV;
flat in vec4 tint;
flat in float glyphKind;
flat in int isShadow;

out vec4 fragColor;

#define shadowPass (isShadow != 0)
#define opacity (tint.a * weight)

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float noise(vec2 p) {
    vec2 base = floor(p);
    vec2 weight = fract(p);
    weight = weight * weight * (3.0 - 2.0 * weight);
    return mix(mix(hash(base), hash(base + vec2(1.0, 0.0)), weight.x),
        mix(hash(base + vec2(0.0, 1.0)), hash(base + vec2(1.0)), weight.x), weight.y);
}

vec2 position() {
    return glyphPoint;
}

// Snaps to the centers of the font's half-pixel grid, so shapes drawn around glyphs stay as crisp as the glyphs.
vec2 snapToHalfPixel(vec2 point) {
    return (floor((point + padding) * 2.0) + 0.5) / 2.0 - padding;
}

float segmentDistance(vec2 point, vec2 a, vec2 b) {
    vec2 ab = b - a;
    float t = clamp(dot(point - a, ab) / max(dot(ab, ab), 0.0001), 0.0, 1.0);
    return length(point - a - ab * t);
}

vec2 localUV() {
    return position() / textSize;
}

// Clip before sampling. The next texel outside this rectangle may be another glyph.
float atlasAlpha(vec2 coord) {
    if (any(lessThan(coord, vec2(0.0))) || any(greaterThanEqual(coord, vec2(1.0)))) return 0.0;
    return textureLod(glyphAtlas, glyphUV.xy + coord * glyphUV.zw, 0.0).a;
}

float coverage(vec2 point) {
    vec2 delta = point - glyphBox.xy;
    delta.x -= italic * (1.0 - 2.0 * delta.y / glyphBox.w);
    vec2 coord = delta / glyphBox.zw;
    if (aaMode == 0) return atlasAlpha(coord);
    vec2 stepUV = fwidth(glyphPoint) * strength / glyphBox.zw;
    float alpha = 0.0;
    // Use fontFilter's full pattern on the glyph. Keep halo probes at four taps.
    if (aaMode == 2 && point == glyphPoint) {
        const vec2 taps[16] = vec2[16](
            vec2(1, 1), vec2(-1, -3), vec2(-3, 2), vec2(4, -1),
            vec2(-5, -2), vec2(2, 5), vec2(5, 3), vec2(3, -5),
            vec2(-2, 6), vec2(0, -7), vec2(-4, -6), vec2(-6, 4),
            vec2(-8, 0), vec2(7, -4), vec2(6, 7), vec2(-7, -8));
        for (int i = 0; i < 16; i++) alpha += atlasAlpha(coord + taps[i] * stepUV);
        alpha /= 16.0;
    } else {
        vec2 a = stepUV * vec2(2.0, 6.0);
        vec2 b = stepUV * vec2(-6.0, 2.0);
        alpha = 0.25 * (atlasAlpha(coord + a) + atlasAlpha(coord - a) + atlasAlpha(coord + b) + atlasAlpha(coord - b));
    }
    return fontBrightness * alpha / (fontBrightness * alpha + (1.0 - fontBrightness) * (1.0 - alpha));
}

vec3 gradient(float value) {
    float scaled = clamp(value, 0.0, 0.99999) * max(1.0, float(paletteCount - 1));
    int first = int(floor(scaled));
    return mix(palette[first], palette[(first + 1 < paletteCount ? first + 1 : paletteCount - 1)], fract(scaled));
}

vec3 cycle(float value) {
    float scaled = fract(value) * float(paletteCount);
    int first = int(floor(scaled));
    int second = first + 1;
    if (second >= paletteCount) second = 0;
    return mix(palette[first], palette[second], fract(scaled));
}

float outline(vec2 point, float radius) {
    float result = 0.0;
    for (int i = 0; i < 12; i++) {
        float angle = float(i) * 0.5235987756;
        result = max(result, coverage(point + vec2(cos(angle), sin(angle)) * radius));
    }
    return result;
}

bool drawShadow(vec2 point) {
    if (!shadowPass) return false;
    float alpha = coverage(point) * opacity * 0.65;
    if (alpha <= 0.001) discard;
    fragColor = vec4(vec3(0.035), alpha);
    return true;
}

float glyphCenterX() {
    return glyphBox.x + 0.5 * glyphBox.z;
}

bool drawShadow() {
    return drawShadow(position());
}

void outputColor(vec3 rgb, float alpha) {
    if (alpha * opacity <= 0.001) discard;
    fragColor = vec4(rgb, clamp(alpha * opacity, 0.0, 1.0));
}

void shadeGlyph();

void main() {
    fragColor = vec4(0.0);
    shadeGlyph();
    fragColor.rgb *= tint.rgb;
    if (fragColor.a <= 0.001) discard;
}
