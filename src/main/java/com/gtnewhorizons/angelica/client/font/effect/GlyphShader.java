package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.client.font.GlyphSpan;
import com.gtnewhorizons.angelica.config.FontConfig;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.FloatBuffer;

public class GlyphShader implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("AngelicaFontEffects");
    private static final int MAX_PALETTE_COLORS = 8;
    private final TextShader shader;
    private final FloatBuffer palette = BufferUtils.createFloatBuffer(MAX_PALETTE_COLORS * 3);
    private final int[] colors;
    private final float paddingScale;
    private final boolean premultipliedAlpha;
    private IntList packedColors;
    private boolean failed;

    public GlyphShader(ResourceLocation fragment, int... colors) {
        this(fragment, 1, false, colors);
    }

    public GlyphShader(ResourceLocation fragment, float paddingScale, boolean premultipliedAlpha, int... colors) {
        if (colors.length == 0 || colors.length > MAX_PALETTE_COLORS)
            throw new IllegalArgumentException("A palette needs one to eight colors");
        if (!Float.isFinite(paddingScale) || paddingScale < 0)
            throw new IllegalArgumentException("Padding scale must be finite and nonnegative");
        this.shader = new TextShader(fragment);
        this.colors = colors.clone();
        this.paddingScale = paddingScale;
        this.premultipliedAlpha = premultipliedAlpha;
    }

    public float padding(float width, float height) {
        return height * paddingScale;
    }

    /**
     * The shader runs once per batch of adjacent glyphs on the same atlas page.
     */
    public boolean bind(GlyphSpan span, FloatBuffer matrix, float lightU, float lightV, boolean lit, float weight) {
        if (failed) return false;
        try {
            shader.bind();
            final IntList overrides = span.style().colors();
            packPalette(overrides);
            GLSMPrograms.glUniformMatrix4(shader.uniform("u_MVPMatrix"), false, matrix);
            GLSMPrograms.glUniform3f(shader.uniform("u_Lightmap"), lightU, lightV, lit ? 1 : 0);
            GLSMPrograms.glUniform1i(shader.uniform("lightmap"), 1);
            GLSMPrograms.glUniform1i(shader.uniform("glyphAtlas"), 0);
            GLSMPrograms.glUniform1i(shader.uniform("paletteCount"), overrides.isEmpty() ? colors.length : overrides.size());
            GLSMPrograms.glUniform1i(shader.uniform("paletteOverridden"), overrides.isEmpty() ? 0 : 1);
            GLSMPrograms.glUniform3(shader.uniform("palette"), palette);
            GLSMPrograms.glUniform2f(shader.uniform("textOrigin"), span.x(), span.y());
            GLSMPrograms.glUniform2f(shader.uniform("textSize"), Math.max(1, span.width()), Math.max(1, span.height()));
            GLSMPrograms.glUniform1i(shader.uniform("aaMode"), FontConfig.fontAAMode);
            shader.uniform1f("strength", FontConfig.fontAAStrength / 120f);
            shader.uniform1f("fontBrightness", 0.625f * FontConfig.fontBrightness + 0.1875f);
            shader.uniform1f("padding", padding(span.width(), span.height()));
            shader.uniform1f("time", (float) (span.seconds() * span.style().speed() % 3600));
            shader.uniform1f("weight", weight);
            shader.uniform1f("italic", span.italic());
            configureUniforms(shader, span);
            configureTextures(shader, span);
            GLSMBlend.tryBlendFuncSeparate(premultipliedAlpha ? GL11.GL_ONE : GL11.GL_SRC_ALPHA,
                GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            return true;
        } catch (RuntimeException failure) {
            failed = true;
            LOGGER.warn("Disabling {} until resource reload", span.style().rendererId(), failure);
            return false;
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }
    }

    private void packPalette(IntList overrides) {
        if (overrides == packedColors || overrides.equals(packedColors)) return;
        palette.clear();
        for (int i = 0; i < MAX_PALETTE_COLORS; i++) {
            int color = overrides.isEmpty() ? colors[Math.min(i, colors.length - 1)]
                : overrides.getInt(Math.min(i, overrides.size() - 1));
            palette.put((color >> 16 & 255) / 255f);
            palette.put((color >> 8 & 255) / 255f);
            palette.put((color & 255) / 255f);
        }
        palette.flip();
        packedColors = overrides;
    }

    /**
     * Supplies effect-specific uniforms after the shared draw parameters have been bound.
     */
    protected void configureUniforms(TextShader shader, GlyphSpan context) {}

    /**
     * Binds effect-specific textures after uniforms and before the glyphs are drawn.
     */
    protected void configureTextures(TextShader shader, GlyphSpan context) {}

    @Override
    public void close() {
        failed = false;
        shader.close();
    }
}
