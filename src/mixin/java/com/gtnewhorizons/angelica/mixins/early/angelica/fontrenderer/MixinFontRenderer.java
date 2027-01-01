package com.gtnewhorizons.angelica.mixins.early.angelica.fontrenderer;

import com.gtnewhorizon.gtnhlib.util.font.IFontParameters;
import com.gtnewhorizons.angelica.client.font.BatchingFontRenderer;
import static com.gtnewhorizons.angelica.client.font.ColorCodeUtils.FORMATTING_CHAR;
import static com.gtnewhorizons.angelica.client.font.ColorCodeUtils.GRADIENT_LENGTH;
import static com.gtnewhorizons.angelica.client.font.ColorCodeUtils.SECTION_X_LENGTH;

import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.client.font.ColorCodeUtils;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import com.gtnewhorizons.angelica.client.font.GlyphLayout;
import com.gtnewhorizons.angelica.compat.GTNHLibCompat;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Random;

/**
 * Fixes the horrible performance of FontRenderer
 * @author eigenraven
 */
@Mixin(FontRenderer.class)
public abstract class MixinFontRenderer implements FontRendererAccessor, IFontParameters {

    @Shadow
    private boolean randomStyle;

    @Shadow
    private boolean boldStyle;

    @Shadow
    private boolean strikethroughStyle;

    @Shadow
    private boolean underlineStyle;

    @Shadow
    private boolean italicStyle;

    @Shadow
    private int[] colorCode;

    @Shadow
    private int textColor;

    @Shadow(remap = false)
    protected abstract void setColor(float r, float g, float b, float a);

    @Shadow
    private float alpha;

    @Shadow
    private float red;

    /** Actually green */
    @Shadow
    private float blue;

    /** Actually blue */
    @Shadow
    private float green;

    @Shadow
    public Random fontRandom;

    @Shadow
    protected int[] charWidth;

    @Shadow
    private boolean unicodeFlag;

    @Shadow
    protected float posX;

    @Shadow
    protected float posY;

    @Shadow
    protected abstract float renderCharAtPos(int p_78278_1_, char p_78278_2_, boolean p_78278_3_);

    @Shadow(remap = false)
    protected abstract void doDraw(float f);

    @Shadow
    @Final
    private static ResourceLocation[] unicodePageLocations;
    @Shadow
    protected byte[] glyphWidth;
    @Shadow
    @Final
    protected ResourceLocation locationFontTexture;
    @Shadow
    @Final
    private TextureManager renderEngine;
    @Shadow
    private boolean bidiFlag;

    @Shadow
    protected abstract String bidiReorder(String p_147647_1_);

    @Shadow(remap = false)
    protected abstract void bindTexture(ResourceLocation location);

    @Unique
    public BatchingFontRenderer angelica$batcher;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void angelica$injectBatcher(GameSettings settings, ResourceLocation fontLocation, TextureManager texManager,
        boolean unicodeMode, CallbackInfo ci) {
        angelica$batcher = new BatchingFontRenderer((FontRenderer) (Object) this, this.charWidth, this.colorCode, this.locationFontTexture);
        if (GTNHLibCompat.HAS_TEXT_PREPROCESSOR) {
            GTNHLibCompat.registerPreprocessor();
        }
    }

    @Unique
    private static boolean angelica$charInRange(char what, char fromInclusive, char toInclusive) {
        return (what >= fromInclusive) && (what <= toInclusive);
    }

    /**
     * Only allow using the batched renderer if we are not in an OpenGL Display List
     * Batched font renderer is not compatible with display lists, and won't really
     * help performance when display lists are already being used anyway.
     */
    @Inject(method = "drawString(Ljava/lang/String;IIIZ)I", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/FontRenderer;enableAlpha()V", shift = At.Shift.AFTER, remap = false), cancellable = true)
    public void angelica$BatchedFontRendererDrawString(String text, int x, int y, int argb, boolean dropShadow, CallbackInfoReturnable<Integer> cir)
    {
        if (GLSMDraws.getListMode() == 0) {
            cir.setReturnValue(angelica$drawStringBatched(text, x, y, argb, dropShadow));
        }
    }

    // Display lists replay vanilla glyphs. Never record transient batch buffers into them.
    @ModifyVariable(method = "renderString", at = @At("HEAD"), argsOnly = true, ordinal = 0, order = 800)
    private String angelica$displayListText(String text) {
        return GLSMDraws.getListMode() != 0 && GlyphLayout.handles(text) ? FontEffects.plainText(text) : text;
    }

    /**
     * See above explanation about batched renderer in display lists.
     */
    @Inject(method = "renderString", at = @At("HEAD"), cancellable = true)
    public void angelica$BatchedFontRendererRenderString(String text, int x, int y, int argb, boolean dropShadow, CallbackInfoReturnable<Integer> cir) {
        if (GLSMDraws.getListMode() == 0) {
            cir.setReturnValue(angelica$drawStringBatched(text, x, y, argb, dropShadow));
        }
    }

    @Override
    public int angelica$drawStringBatched(String text, int x, int y, int argb, boolean dropShadow) {
        if (text == null)
        {
            return 0;
        }
        else
        {
            final boolean effects = GlyphLayout.handles(text);
            if (!effects) text = ColorCodeUtils.convertAmpersandToSectionX(text);

            if (this.bidiFlag && !effects)
            {
                text = this.bidiReorder(text);
            }

            if ((argb & 0xfc000000) == 0)
            {
                argb |= 0xff000000;
            }

            this.red = (float)(argb >> 16 & 255) / 255.0F;
            this.blue = (float)(argb >> 8 & 255) / 255.0F;
            this.green = (float)(argb & 255) / 255.0F;
            this.alpha = (float)(argb >> 24 & 255) / 255.0F;
            GLSMCurrentAttribs.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            this.posX = (float)x;
            this.posY = (float)y;
            if (effects) return (int) Math.ceil(angelica$batcher.drawFormatted(text, x, y, argb, dropShadow, unicodeFlag));
            return (int) angelica$batcher.drawString(x, y, argb, dropShadow, unicodeFlag, text, 0, text.length());
        }
    }

    @Override
    public String angelica$visualOrder(String text) {
        return bidiReorder(text);
    }

    @Override
    public BatchingFontRenderer angelica$getBatcher() {
        return angelica$batcher;
    }

    @Override
    public void angelica$bindTexture(ResourceLocation location) { this.bindTexture(location); }

    @Inject(method = "getCharWidth", at = @At("HEAD"), cancellable = true)
    public void getCharWidth(char c, CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue((int) angelica$getBatcher().getCharWidthFine(c));
    }

    @Override
    public float getGlyphScaleX() {
        return angelica$getBatcher().getGlyphScaleX();
    }

    @Override
    public float getGlyphScaleY() {
        return angelica$getBatcher().getGlyphScaleY();
    }

    @Override
    public float getGlyphSpacing() {
        return angelica$getBatcher().getGlyphSpacing();
    }

    @Override
    public float getWhitespaceScale() {
        return angelica$getBatcher().getWhitespaceScale();
    }

    @Override
    public float getShadowOffset() {
        return angelica$getBatcher().getShadowOffset();
    }

    @Override
    public float getCharWidthFine(char chr) {
        return angelica$getBatcher().getCharWidthFine(chr);
    }

    @Inject(method = "getFormatFromString", at = @At("HEAD"), cancellable = true, order = 800)
    private static void angelica$getFormatFromString(String text, CallbackInfoReturnable<String> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(GlyphLayout.continuation(text));
            return;
        }
        if (!AngelicaConfig.enableRGBColors) return;
        cir.setReturnValue(angelica$extractFormat(text));
    }

    @Unique private static final StringBuilder EXTRACT_STYLES = new StringBuilder();
    @Unique private static final StringBuilder EXTRACT_EFFECTS = new StringBuilder();
    /** Kept apart from the effects above: a colour code clears these without clearing wave or dinnerbone. */
    @Unique private static final StringBuilder EXTRACT_CUSTOM = new StringBuilder();
    @Unique private static final StringBuilder EXTRACT_COLOR = new StringBuilder();
    @Unique private static final StringBuilder EXTRACT_RESULT = new StringBuilder();

    @Unique
    private static String angelica$extractFormat(String text) {
        text = ColorCodeUtils.convertAmpersandToSectionX(text);
        final int len = text.length();
        if (len < 2) return "";

        String lastColor = "";
        final StringBuilder styles = EXTRACT_STYLES; styles.setLength(0);
        final StringBuilder effects = EXTRACT_EFFECTS; effects.setLength(0);
        final StringBuilder custom = EXTRACT_CUSTOM; custom.setLength(0);

        for (int i = 0; i < len - 1; i++) {
            if (text.charAt(i) != FORMATTING_CHAR) continue;
            final char code = Character.toLowerCase(text.charAt(i + 1));

            if (code == 'g' && i + GRADIENT_LENGTH <= len && ColorCodeUtils.isValidSectionX(text, i + 2) && ColorCodeUtils.isValidSectionX(text, i + 2 + SECTION_X_LENGTH)) {
                final StringBuilder cb = EXTRACT_COLOR; cb.setLength(0);
                for (int j = 0; j < GRADIENT_LENGTH; j++) cb.append(text.charAt(i + j));
                lastColor = cb.toString();
                styles.setLength(0);
                effects.setLength(0);
                custom.setLength(0);
                i += GRADIENT_LENGTH - 1;
                continue;
            }

            if (code == 'x' && i + SECTION_X_LENGTH <= len && ColorCodeUtils.isValidSectionX(text, i)) {
                final StringBuilder cb = EXTRACT_COLOR; cb.setLength(0);
                for (int j = 0; j < SECTION_X_LENGTH; j++) cb.append(text.charAt(i + j));
                lastColor = cb.toString();
                styles.setLength(0);
                effects.setLength(0);
                custom.setLength(0);
                i += SECTION_X_LENGTH - 1;
                continue;
            }

            if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) {
                lastColor = ColorCodeUtils.sectionPrefix(code);
                styles.setLength(0);
                effects.setLength(0);
                custom.setLength(0);
                i++;
            } else if (code == 'r') {
                lastColor = "";
                styles.setLength(0);
                effects.setLength(0);
                custom.setLength(0);
                i++;
            } else if (code >= 'k' && code <= 'o') {
                styles.append(ColorCodeUtils.sectionPrefix(code));
                i++;
            } else if (code == 'u') {
                if (i + 2 + SECTION_X_LENGTH <= len && ColorCodeUtils.isValidSectionX(text, i + 2)) {
                    final StringBuilder cb = EXTRACT_COLOR;
                    cb.setLength(0);
                    for (int j = 0; j < 2 + SECTION_X_LENGTH; j++) cb.append(text.charAt(i + j));
                    effects.append(cb);
                    i += 1 + SECTION_X_LENGTH;
                } else {
                    effects.append(ColorCodeUtils.sectionPrefix(code));
                    i++;
                }
            } else if (code == 'q') {
                effects.append(ColorCodeUtils.sectionPrefix(code));
                custom.setLength(0);
                i++;
            } else if (code == 'z' || code == 'v') {
                effects.append(ColorCodeUtils.sectionPrefix(code));
                i++;
            } else if (FontEffectRegistry.isRegistered(code)) {
                // Every occurrence, so a pair that toggled off stays off on the next line.
                custom.append(ColorCodeUtils.sectionPrefix(code));
                i++;
            } else {
                i++;
            }
        }

        if (styles.length() == 0 && effects.length() == 0 && custom.length() == 0) return lastColor;
        final StringBuilder result = EXTRACT_RESULT; result.setLength(0);
        result.append(lastColor).append(styles).append(effects).append(custom);
        return result.toString();
    }

    @Inject(method = "getStringWidth", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$measureEffectText(String text, CallbackInfoReturnable<Integer> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue((int) Math.ceil(GlyphLayout.get((FontRenderer) (Object) this, text).width()));
        }
    }

    @Inject(method = "trimStringToWidth(Ljava/lang/String;I)Ljava/lang/String;", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$trimEffectText(String text, int width, CallbackInfoReturnable<String> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(GlyphLayout.trim((FontRenderer) (Object) this, text, width, false));
        }
    }

    @Inject(method = "trimStringToWidth(Ljava/lang/String;IZ)Ljava/lang/String;", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$trimEffectText(String text, int width, boolean reverse, CallbackInfoReturnable<String> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(GlyphLayout.trim((FontRenderer) (Object) this, text, width, reverse));
        }
    }

    @Inject(method = "sizeStringToWidth", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$effectSourceLength(String text, int width, CallbackInfoReturnable<Integer> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(GlyphLayout.sizeToWidth((FontRenderer) (Object) this, text, width));
        }
    }

    @Inject(method = "listFormattedStringToWidth", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$wrapEffectText(String text, int width, CallbackInfoReturnable<List<String>> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(GlyphLayout.wrap((FontRenderer) (Object) this, text, width));
        }
    }

    @Inject(method = "wrapFormattedStringToWidth", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$wrapEffectString(String text, int width, CallbackInfoReturnable<String> cir) {
        if (GlyphLayout.handles(text)) {
            cir.setReturnValue(String.join("\n", GlyphLayout.wrap((FontRenderer) (Object) this, text, width)));
        }
    }

    @Inject(method = "drawSplitString", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$drawWrappedEffect(String text, int x, int y, int width, int color, CallbackInfo ci) {
        if (!GlyphLayout.handles(text)) return;
        final FontRenderer font = (FontRenderer) (Object) this;
        float lineY = y;
        for (String line : GlyphLayout.wrap(font, text, width)) {
            font.drawString(line, x, (int) lineY, color);
            lineY += GlyphLayout.fontHeight(font);
        }
        ci.cancel();
    }

    @Inject(method = "splitStringWidth", at = @At("HEAD"), cancellable = true, order = 800)
    private void angelica$wrappedHeight(String text, int width, CallbackInfoReturnable<Integer> cir) {
        if (!GlyphLayout.handles(text)) return;
        final FontRenderer font = (FontRenderer) (Object) this;
        cir.setReturnValue((int) Math.ceil(GlyphLayout.wrap(font, text, width).size() * GlyphLayout.fontHeight(font)));
    }

    @ModifyVariable(method = "getStringWidth", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private String angelica$convertBeforeWidth(String str) {
        return ColorCodeUtils.convertAmpersandToSectionX(str);
    }

    @ModifyVariable(method = "listFormattedStringToWidth", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private String angelica$convertBeforeListWrap(String str) {
        return ColorCodeUtils.convertAmpersandToSectionX(str);
    }

    @ModifyVariable(method = "wrapFormattedStringToWidth", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private String angelica$convertBeforeWrap(String str) {
        return ColorCodeUtils.convertAmpersandToSectionX(str);
    }
}
