package net.coderbot.iris.gui.screen;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.gui.element.IrisGuiSlot;
import net.coderbot.iris.gui.element.widget.IrisButton;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ShaderLoadFailedScreen extends GuiScreen {
    private static final int ROW_HEIGHT = 10;

    private final GuiScreen parent;
    private final String heading;
    private final String message;
    private final List<String> rows = new ArrayList<>();
    private MessageList messageList;

    public ShaderLoadFailedScreen(GuiScreen parent, ShaderLoadFailure failure) {
        this.parent = parent;
        this.heading = failure.file() != null ? failure.pack() + ": " + failure.summary().getUnformattedText() : failure.pack();
        this.message = failure.reason().getUnformattedText();
    }

    @Override
    public void initGui() {
        this.rows.clear();
        for (String line : this.message.replace("\r", "").replace("\t", "    ").split("\n")) {
            this.rows.addAll(this.fontRendererObj.listFormattedStringToWidth(line, this.width - 40));
        }
        this.messageList = new MessageList();

        final int y = this.height - 27;
        this.buttonList.add(new IrisButton(this.width / 2 - 154, y, 100, 20, I18n.format("options.iris.back"), button -> this.mc.displayGuiScreen(this.parent)));
        this.buttonList.add(new IrisButton(this.width / 2 - 50, y, 100, 20, I18n.format("options.iris.loadFailed.reload"), button -> this.reload()));
        this.buttonList.add(new IrisButton(this.width / 2 + 54, y, 100, 20, I18n.format("options.iris.loadFailed.copy"), button -> setClipboardString(this.heading + "\n" + this.message)));
    }

    private void reload() {
        try {
            Iris.reload();
        } catch (IOException e) {
            Iris.logger.error("Error while reloading shaders", e);
        }
        this.mc.displayGuiScreen(ShaderLoadFailure.screenOver(this.parent));
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        this.messageList.drawScreen(mouseX, mouseY, partialTicks);
        super.drawScreen(mouseX, mouseY, partialTicks);

        this.drawCenteredString(this.fontRendererObj, I18n.format("options.iris.loadFailed.title"), this.width / 2, 8, 0xFFFFFF);
        this.drawCenteredString(this.fontRendererObj, this.fontRendererObj.trimStringToWidth(this.heading, this.width - 20), this.width / 2, 20, 0xFF5555);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (!this.messageList.mouseClicked(mouseX, mouseY, mouseButton)) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
        }
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int state) {
        if (state == -1 || !this.messageList.mouseReleased(mouseX, mouseY, state)) {
            super.mouseMovedOrUp(mouseX, mouseY, state);
        }
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button instanceof IrisButton irisButton) {
            irisButton.onPress();
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            this.mc.displayGuiScreen(this.parent);
        }
    }

    private class MessageList extends IrisGuiSlot {
        MessageList() {
            super(ShaderLoadFailedScreen.this.mc, ShaderLoadFailedScreen.this.width, ShaderLoadFailedScreen.this.height, 36, ShaderLoadFailedScreen.this.height - 44, ROW_HEIGHT);
            this.setRenderBackground(false);
        }

        @Override
        protected int getSize() {
            return rows.size();
        }

        @Override
        protected boolean isSelected(int index) {
            return false;
        }

        @Override
        protected void drawBackground() {}

        @Override
        public int getListWidth() {
            return this.width - 40;
        }

        @Override
        protected void drawSlot(int index, int x, int y, int slotHeight, Tessellator tessellator, int mouseX, int mouseY) {
            drawString(fontRendererObj, rows.get(index), x, y, 0xE0E0E0);
        }
    }
}
