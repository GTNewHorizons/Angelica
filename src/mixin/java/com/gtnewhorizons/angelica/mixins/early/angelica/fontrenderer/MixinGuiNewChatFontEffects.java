package com.gtnewhorizons.angelica.mixins.early.angelica.fontrenderer;

import com.gtnewhorizons.angelica.client.font.GlyphLayout;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.GuiNewChat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiNewChat.class)
public abstract class MixinGuiNewChatFontEffects {

    @WrapOperation(
        method = "func_146237_a",
        at = @At(value = "INVOKE", target = "Ljava/lang/String;substring(I)Ljava/lang/String;", remap = false))
    private String angelica$continueEffect(String text, int start, Operation<String> original) {
        String suffix = original.call(text, start);
        if (suffix.isEmpty() || !GlyphLayout.handles(text)) return suffix;
        return GlyphLayout.continuation(text.substring(0, start)) + suffix;
    }

    @WrapOperation(
        method = "func_146237_a",
        at = @At(value = "INVOKE", target = "Ljava/lang/String;lastIndexOf(Ljava/lang/String;)I", remap = false))
    private int angelica$visibleWordBoundary(String text, String delimiter, Operation<Integer> original) {
        return delimiter.equals(" ") && GlyphLayout.handles(text) ? GlyphLayout.lastSpace(text) : original.call(text, delimiter);
    }
}
