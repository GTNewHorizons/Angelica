package com.gtnewhorizons.angelica.mixins.interfaces;

import net.minecraft.client.gui.GuiButton;

import java.util.List;

public interface GuiScreenInputAccessor {
    void angelica$mouseClicked(int mouseX, int mouseY, int mouseButton);

    void angelica$mouseMovedOrUp(int mouseX, int mouseY, int state);

    void angelica$keyTyped(char typedChar, int keyCode);

    List<GuiButton> angelica$getButtonList();
}
