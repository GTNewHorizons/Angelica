package com.gtnewhorizons.angelica.mixins.early.angelica.fontrenderer;

import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.client.font.FontEffectParser;
import net.minecraft.util.EnumChatFormatting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(EnumChatFormatting.class)
public abstract class MixinEnumChatFormattingFontEffects {

    @ModifyVariable(method = "getTextWithoutFormattingCodes", at = @At("HEAD"), argsOnly = true)
    private static String angelica$stripEffects(String text) {
        return FontEffectParser.containsMarkers(text) ? FontEffects.plainText(text) : text;
    }
}
