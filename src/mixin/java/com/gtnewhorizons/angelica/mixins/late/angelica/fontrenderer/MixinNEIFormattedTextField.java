package com.gtnewhorizons.angelica.mixins.late.angelica.fontrenderer;

import codechicken.nei.FormattedTextField;
import com.gtnewhorizons.angelica.client.font.FontEffectParser;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiTextField;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FormattedTextField.class, remap = false)
public abstract class MixinNEIFormattedTextField extends GuiTextField {

    public MixinNEIFormattedTextField(FontRenderer font, int x, int y, int width, int height) {
        super(font, x, y, width, height);
    }

    @WrapOperation(
        method = "setText",
        remap = true,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/EnumChatFormatting;getTextWithoutFormattingCodes(Ljava/lang/String;)Ljava/lang/String;",
            remap = true))
    private String angelica$preserveEditableEffects(String p_110646_0_, Operation<String> original) {
        return FontEffectParser.containsMarkers(p_110646_0_) ? p_110646_0_ : original.call(p_110646_0_);
    }

    @Inject(method = "drawTextBox", remap = true, at = @At("HEAD"), cancellable = true)
    private void angelica$drawEffectInput(CallbackInfo ci) {
        if (FontEffectParser.containsMarkers(getText())) {
            super.drawTextBox();
            ci.cancel();
        }
    }
}
