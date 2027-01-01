package com.gtnewhorizons.angelica.mixins.early.angelica.fontrenderer;

import com.gtnewhorizons.angelica.client.font.GlyphFieldView;
import com.gtnewhorizons.angelica.client.font.GlyphLayout;
import com.gtnewhorizons.angelica.client.font.GlyphLayout.Layout;
import com.gtnewhorizons.angelica.client.font.TypewriterTimeline;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiTextField;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiTextField.class)
public abstract class MixinGuiTextFieldFontEffects {

    @Shadow
    @Final
    private FontRenderer field_146211_a;

    @Shadow
    private String text;

    @Shadow
    private int lineScrollOffset;

    @Shadow
    private int cursorPosition;

    @Unique
    private GlyphFieldView angelica$effectView;

    @Unique
    private int angelica$visibleEnd;

    @Unique
    private GlyphFieldView angelica$view() {
        if (!GlyphLayout.handles(text)) {
            angelica$effectView = null;
            return null;
        }
        Layout layout = GlyphLayout.get(field_146211_a, text);
        if (angelica$effectView == null || !angelica$effectView.matches(text, layout))
            angelica$effectView = new GlyphFieldView(text, layout);
        return angelica$effectView;
    }

    @WrapOperation(
        method = { "drawTextBox", "mouseClicked", "setSelectionPos" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;trimStringToWidth(Ljava/lang/String;I)Ljava/lang/String;"))
    private String angelica$trimVisibleRange(FontRenderer font, String value, int width, Operation<String> original) {
        GlyphFieldView view = angelica$view();
        if (view == null) return original.call(font, value, width);
        String visible = view.trim(lineScrollOffset, lineScrollOffset + value.length(), width, false);
        // Preserve source bounds before other mixins prepend formatting to the draw arguments.
        angelica$visibleEnd = lineScrollOffset + visible.length();
        return visible;
    }

    @WrapOperation(
        method = "setSelectionPos",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;trimStringToWidth(Ljava/lang/String;IZ)Ljava/lang/String;"))
    private String angelica$trimScrollRange(FontRenderer font, String value, int width, boolean reverse,
        Operation<String> original) {
        GlyphFieldView view = angelica$view();
        return view == null ? original.call(font, value, width, reverse) : view.trim(0, value.length(), width, reverse);
    }

    @WrapOperation(
        method = "drawTextBox",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;drawStringWithShadow(Ljava/lang/String;III)I",
            ordinal = 0))
    private int angelica$drawBeforeCursor(FontRenderer font, String value, int x, int y, int color,
        Operation<Integer> original) {
        GlyphFieldView view = angelica$view();
        int end = cursorPosition >= lineScrollOffset && cursorPosition <= angelica$visibleEnd ? cursorPosition
            : angelica$visibleEnd;
        return angelica$drawStill(original, font, view == null ? value : view.slice(lineScrollOffset, end), x, y, color);
    }

    @Unique
    private static int angelica$drawStill(Operation<Integer> original, FontRenderer font, String value, int x, int y,
        int color) {
        TypewriterTimeline.INSTANCE.beginStill();
        try {
            return original.call(font, value, x, y, color);
        } finally {
            TypewriterTimeline.INSTANCE.endStill();
        }
    }

    @WrapOperation(
        method = "drawTextBox",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;drawStringWithShadow(Ljava/lang/String;III)I",
            ordinal = 1))
    private int angelica$drawAfterCursor(FontRenderer font, String value, int x, int y, int color,
        Operation<Integer> original) {
        GlyphFieldView view = angelica$view();
        return angelica$drawStill(
            original,
            font,
            view == null ? value : view.slice(cursorPosition, angelica$visibleEnd),
            x,
            y,
            color);
    }

    @WrapOperation(
        method = "drawTextBox",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;getStringWidth(Ljava/lang/String;)I"))
    private int angelica$measureSelection(FontRenderer font, String value, Operation<Integer> original) {
        GlyphFieldView view = angelica$view();
        return view == null ? original.call(font, value)
            : view.width(lineScrollOffset, lineScrollOffset + value.length());
    }
}
