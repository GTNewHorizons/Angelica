package com.gtnewhorizons.angelica.client.gui;

import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry.Entry;
import com.gtnewhorizons.angelica.client.font.GlyphLayout;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

public class FontEffectsScreen extends GuiScreen {

    private static final int ROW_BUTTON = 20;
    private final Set<Entry> selected = new LinkedHashSet<>();
    private boolean palette;
    private GuiTextField sample;
    private GuiButton[] rowButtons;
    private List<Entry> entries;
    private List<String> labels;
    private int page;
    private int rows;

    @Override
    public void initGui() {
        final String previous = sample == null ? I18n.format("angelica.font.effects.sample") : sample.getText();
        sample = new GuiTextField(fontRendererObj, 14, 29, width - 28, 18);
        sample.setMaxStringLength(160);
        sample.setText(previous);
        sample.setFocused(true);
        rows = Math.max(1, (height - 101) / Math.max(23, (int) (GlyphLayout.fontHeight(fontRendererObj) * 2.8f)));
        updateEntries();
        page = Math.min(page, pages() - 1);
        buttonList.clear();
        buttonList.add(new GuiButton(10, 12, 4, 22, 20, "<"));
        buttonList.add(new GuiButton(11, width - 34, 4, 22, 20, ">"));
        buttonList.add(new GuiButton(0, width / 2 - 100, height - 26, 96, 20, paletteLabel()));
        buttonList.add(new GuiButton(1, width / 2 + 4, height - 26, 96, 20, I18n.format("angelica.font.effects.clear")));
        final int step = (height - 91) / rows;
        rowButtons = new GuiButton[rows];
        for (int i = 0; i < rows; i++) {
            rowButtons[i] = new GuiButton(ROW_BUTTON + i, 9, 53 + i * step + (step - 18) / 2, 18, 18, "+");
            buttonList.add(rowButtons[i]);
        }
    }

    private String paletteLabel() {
        return (palette ? "§a✓ " : "") + I18n.format("angelica.font.effects.palette");
    }

    private void updateEntries() {
        if (entries == FontEffectRegistry.entries()) return;
        entries = FontEffectRegistry.entries();
        labels = entries.stream().map(entry -> {
            final String alias = entry.code() == 0 ? FontEffectFormat.aliasFor(entry.id()) : String.valueOf(entry.code());
            final String name = FontEffectLabels.name(entry);
            return alias.isEmpty() ? name : "[" + alias + "] " + name;
        }).toList();
    }

    private int pages() {
        return Math.max(1, (entries.size() + rows - 1) / rows);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        updateEntries();
        drawCenteredString(fontRendererObj, I18n.format("angelica.font.effects.title", page + 1, pages()), width / 2, 10, 0xFFFFFF);
        sample.drawTextBox();
        final int x = Math.min(width / 2, 212);
        final int step = (height - 91) / rows;
        final boolean full = namedCount() >= 3;
        for (int i = 0; i < rows; i++) {
            final int index = page * rows + i;
            final GuiButton button = rowButtons[i];
            button.visible = index < entries.size();
            if (!button.visible) continue;
            final Entry entry = entries.get(index);
            button.displayString = selected.contains(entry) ? "§a✓" : "+";
            button.enabled = entry.enabled() && (selected.contains(entry) || entry.code() != 0 || !full);
            final int y = 53 + i * step + (step - fontRendererObj.FONT_HEIGHT) / 2;
            final String label = labels.get(index);
            fontRendererObj.drawString(fontRendererObj.trimStringToWidth(label, x - 39), 31, y, 0xB5C3D1);
            final String line = entry.enabled() ? preview(entry) : I18n.format("angelica.font.effects.off");
            fontRendererObj.drawStringWithShadow(fontRendererObj.trimStringToWidth(line, width - x - 16), x, y, 0xFFFFFF);
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private int namedCount() {
        int count = 0;
        for (Entry entry : selected) if (entry.code() == 0) count++;
        return count;
    }

    private String preview(Entry entry) {
        if (selected.isEmpty() && !palette) return entry.prefix() + sample.getText() + "§r";
        final StringJoiner names = new StringJoiner("+");
        boolean shader = entry.shader() != null;
        for (Entry other : selected) {
            if (other != entry && other.enabled()) {
                names.add(other.id());
                shader |= other.shader() != null;
            }
        }
        names.add(entry.id());
        final String colors = palette && shader ? ";#42efff,#ffcb50,#ff65ba,#89fff5" : "";
        return "§{" + names + colors + "}" + sample.getText() + "§r";
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id >= ROW_BUTTON) {
            final Entry entry = entries.get(page * rows + button.id - ROW_BUTTON);
            if (!selected.add(entry)) selected.remove(entry);
        } else if (button.id >= 10) {
            page = Math.floorMod(page + (button.id == 10 ? -1 : 1), pages());
        } else if (button.id == 0) {
            palette = !palette;
            button.displayString = paletteLabel();
        } else {
            selected.clear();
        }
    }

    @Override
    protected void keyTyped(char character, int keyCode) {
        if (!sample.textboxKeyTyped(character, keyCode)) super.keyTyped(character, keyCode);
    }

    @Override
    protected void mouseClicked(int x, int y, int button) {
        super.mouseClicked(x, y, button);
        sample.mouseClicked(x, y, button);
    }

    @Override
    public void updateScreen() {
        sample.updateCursorCounter();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
