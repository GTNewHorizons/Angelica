package com.gtnewhorizons.angelica.mixins.early.angelica.debug;

import com.gtnewhorizons.angelica.mixins.interfaces.GuiScreenInputAccessor;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(GuiScreen.class)
public abstract class MixinGuiScreen_FlybyInput implements GuiScreenInputAccessor {
    @Invoker("mouseClicked")
    public abstract void angelica$mouseClicked(int mouseX, int mouseY, int mouseButton);

    @Invoker("mouseMovedOrUp")
    public abstract void angelica$mouseMovedOrUp(int mouseX, int mouseY, int state);

    @Invoker("keyTyped")
    public abstract void angelica$keyTyped(char typedChar, int keyCode);

    @Accessor("buttonList")
    public abstract List<GuiButton> angelica$getButtonList();
}
