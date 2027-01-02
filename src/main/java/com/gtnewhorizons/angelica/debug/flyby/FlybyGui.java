package com.gtnewhorizons.angelica.debug.flyby;

import com.gtnewhorizons.angelica.client.gui.ScrollableGuiScreen;
import com.gtnewhorizons.angelica.compat.mojang.Element;
import com.gtnewhorizons.angelica.compat.mojang.ParentElement;
import com.gtnewhorizons.angelica.mixins.interfaces.GuiScreenInputAccessor;
import cpw.mods.fml.common.FMLCommonHandler;
import me.flashyreese.mods.reeses_sodium_options.client.gui.frame.components.SearchTextFieldComponent;
import me.jellysquid.mods.sodium.client.gui.options.Option;
import me.jellysquid.mods.sodium.client.gui.options.control.ControlElement;
import me.jellysquid.mods.sodium.client.gui.options.control.element.SodiumControlElementFactory.SliderControlElement;
import me.jellysquid.mods.sodium.client.gui.utils.Rect2i;
import me.jellysquid.mods.sodium.client.gui.widgets.FlatButtonWidget;
import me.jellysquid.mods.sodium.client.util.Dim2i;
import net.coderbot.iris.gui.element.ShaderPackOptionList;
import net.coderbot.iris.gui.element.ShaderPackSelectionList;
import net.coderbot.iris.gui.element.widget.AbstractElementWidget;
import net.coderbot.iris.gui.element.widget.SliderElementWidget;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.input.Keyboard;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

final class FlybyGui {

    private static final Logger LOGGER = LogManager.getLogger("Angelica/Flyby");
    private static final String PREFIX = "gui ";
    private static final int UNBOUND_KEY_STAND_IN = Keyboard.KEY_F15;
    private static final int MAX_SLIDER_STEPS = 1000;

    record Target(String text, int x, int y, int row) {}

    static boolean handles(String line) {
        return line.startsWith(PREFIX);
    }

    static void run(String line) {
        final String step = line.substring(PREFIX.length()).trim();
        String failure;
        try {
            failure = execute(Minecraft.getMinecraft(), step);
        } catch (RuntimeException e) {
            LOGGER.warn("Flyby gui: {} FAIL", step, e);
            return;
        }
        if (failure == null) {
            LOGGER.info("Flyby gui: {} ok", step);
        } else {
            LOGGER.warn("Flyby gui: {} FAIL {}", step, failure);
        }
    }

    static String verb(String step) {
        final int space = step.indexOf(' ');
        return space < 0 ? step : step.substring(0, space);
    }

    static String text(String step) {
        final int space = step.indexOf(' ');
        return space < 0 ? "" : step.substring(space + 1).trim();
    }

    static String visible(String text) {
        return EnumChatFormatting.getTextWithoutFormattingCodes(text).trim();
    }

    static <T> List<T> matching(List<T> items, Function<T, String> text, String wanted) {
        final List<T> hits = new ArrayList<>();
        for (T item : items) {
            if (visible(text.apply(item)).equals(wanted)) hits.add(item);
        }
        return hits;
    }

    private static @Nullable String execute(Minecraft mc, String step) {
        final String text = text(step);
        final GuiScreen screen = mc.currentScreen;
        switch (verb(step)) {
            case "open" -> {
                if (screen != null) return "a screen is already open: " + screen.getClass().getSimpleName();
                switch (text) {
                    case "menu" -> mc.displayInGameMenu();
                    case "chat" -> mc.displayGuiScreen(new GuiChat());
                    default -> { return "can open only menu or chat"; }
                }
                return null;
            }
            case "press" -> {
                return pressKeybind(mc, text);
            }
            case "hold" -> {
                return holdKeybind(mc, text);
            }
            case "clipboard" -> {
                LOGGER.info("Flyby gui: clipboard {}", GuiScreen.getClipboardString().replace("\\", "\\\\").replace("\n", "\\n"));
                return null;
            }
            default -> { }
        }
        if (screen == null) return "no screen is open";
        return switch (verb(step)) {
            case "click" -> click(mc, screen, text);
            case "slider" -> slider(screen, text);
            case "drag" -> drag(screen, text);
            case "release" -> release(screen);
            case "search" -> search(screen, text);
            case "type" -> type(screen, text);
            case "key" -> key(screen, text);
            case "scroll" -> scroll(screen, text);
            case "chatclick" -> chatClick(mc, screen, text);
            default -> "unknown step";
        };
    }

    private static @Nullable String click(Minecraft mc, GuiScreen screen, String text) {
        final List<Target> hits = matching(targets(screen), Target::text, text);
        if (screen instanceof ShaderPackScreen packs && packs.getShaderPackList() != null) {
            final ShaderPackSelectionList list = packs.getShaderPackList();
            int row = list.indexOf(text);
            if (row < 0 && visible(list.getTopButtonRow().label()).equals(text)) row = list.topButtonRowIndex();
            if (row >= 0) hits.add(new Target(text, 0, 0, row));
        }
        if (hits.size() != 1) return (hits.isEmpty() ? "no match" : hits.size() + " matches") + ", candidates: " + candidates(screen);
        Target target = hits.get(0);
        if (target.row() >= 0) {
            target = packRow((ShaderPackScreen) screen, target);
            if (target == null) return "pack row not reachable";
        }
        if (target.y() < 0 || target.y() >= screen.height) return "'" + text + "' is off screen at y " + target.y();
        clickAt(mc, screen, target.x(), target.y());
        return null;
    }

    private static @Nullable String slider(GuiScreen screen, String text) {
        final int value = Integer.parseInt(verb(text));
        final String name = text(text);
        final List<SliderControlElement> hits = matching(elementsOf(screen, SliderControlElement.class), s -> s.getOption().getName(), name);
        if (hits.size() != 1) return hits.size() + " sliders named " + name;
        final SliderControlElement slider = hits.get(0);
        final Rect2i track = slider.getSliderBounds();
        clickAt(Minecraft.getMinecraft(), screen, track.getX() + track.getWidth() / 2, track.getY() + track.getHeight() / 2);
        final Option<Integer> option = slider.getOption();
        for (int i = 0; i < MAX_SLIDER_STEPS && option.getValue() != value; i++) {
            final int before = option.getValue();
            input(screen).angelica$keyTyped('\0', before < value ? Keyboard.KEY_RIGHT : Keyboard.KEY_LEFT);
            if (option.getValue() == before) return "slider stuck at " + before;
        }
        return option.getValue() == value ? null : "slider at " + option.getValue();
    }

    private static @Nullable String drag(GuiScreen screen, String option) {
        if (!(screen instanceof ShaderPackScreen packs) || packs.getShaderOptionList() == null) return "no shader pack settings are open";
        for (AbstractElementWidget<?> widget : packs.getShaderOptionList().getElementWidgets()) {
            if (widget instanceof SliderElementWidget slider && slider.getCommentKey().equals("option." + option + ".comment")) {
                slider.mouseClicked(0, 0, 0);
                return null;
            }
        }
        return "no slider for " + option;
    }

    private static @Nullable String release(GuiScreen screen) {
        input(screen).angelica$mouseMovedOrUp(0, 0, 0);
        return null;
    }

    private static @Nullable String search(GuiScreen screen, String text) {
        if (screen instanceof ShaderPackScreen packs) {
            final ShaderPackOptionList options = packs.getShaderOptionList();
            if (options == null) return "no shader pack settings are open";
            options.updateSearchQuery(text);
            return null;
        }
        final List<SearchTextFieldComponent> fields = elementsOf(screen, SearchTextFieldComponent.class);
        if (fields.size() != 1) return fields.size() + " search fields";
        final Dim2i dim = fields.get(0).getDim();
        clickAt(Minecraft.getMinecraft(), screen, dim.getCenterX(), dim.getCenterY());
        return type(screen, text);
    }

    private static @Nullable String type(GuiScreen screen, String text) {
        for (int i = 0; i < text.length(); i++) {
            input(screen).angelica$keyTyped(text.charAt(i), 0);
        }
        return null;
    }

    private static @Nullable String key(GuiScreen screen, String name) {
        final int code = Keyboard.getKeyIndex(name);
        if (code == Keyboard.KEY_NONE) return "no key named " + name;
        input(screen).angelica$keyTyped('\0', code);
        return null;
    }

    private static @Nullable String scroll(GuiScreen screen, String text) {
        final int notches = Integer.parseInt(text);
        final GuiSlot list = onlyList(screen);
        if (list != null) {
            list.amountScrolled += notches * list.slotHeight / 2.0f;
            return null;
        }
        if (screen instanceof ScrollableGuiScreen scrollable) {
            for (Element child : scrollable.children()) {
                child.mouseScrolled(screen.width / 2.0, screen.height / 2.0, -120.0 * notches);
            }
            return null;
        }
        return "nothing to scroll on " + screen.getClass().getSimpleName();
    }

    private static @Nullable String chatClick(Minecraft mc, GuiScreen screen, String text) {
        if (!(screen instanceof GuiChat chatScreen)) return "chat is not open";
        final GuiNewChat chat = mc.ingameGUI.getChatGUI();
        final int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        for (int y = 0; y < mc.displayHeight; y += scale) {
            for (int x = 0; x < mc.displayWidth / 2; x += scale) {
                final IChatComponent component = chat.func_146236_a(x, y);
                if (component == null || !visible(component.getUnformattedTextForChat()).equals(text)) continue;
                final ClickEvent event = component.getChatStyle().getChatClickEvent();
                if (event == null || event.getAction() != ClickEvent.Action.RUN_COMMAND) return "no command behind " + text;
                chatScreen.func_146403_a(event.getValue());
                return null;
            }
        }
        return "no chat component " + text;
    }

    private static @Nullable String pressKeybind(Minecraft mc, String description) {
        final KeyBinding binding = keybind(mc, description);
        if (binding == null) return "no keybind " + description;
        final boolean unbound = binding.getKeyCode() == Keyboard.KEY_NONE;
        if (unbound) rebind(binding, UNBOUND_KEY_STAND_IN);
        try {
            final int code = binding.getKeyCode();
            KeyBinding.setKeyBindState(code, true);
            KeyBinding.onTick(code);
            FMLCommonHandler.instance().fireKeyInput();
            KeyBinding.setKeyBindState(code, false);
        } finally {
            if (unbound) rebind(binding, Keyboard.KEY_NONE);
        }
        return null;
    }

    private static @Nullable String holdKeybind(Minecraft mc, String text) {
        final boolean down = "on".equals(verb(text));
        if (!down && !"off".equals(verb(text))) return "hold needs on or off";
        final KeyBinding binding = keybind(mc, text(text));
        if (binding == null || binding.getKeyCode() == Keyboard.KEY_NONE) return "no bound keybind " + text(text);
        KeyBinding.setKeyBindState(binding.getKeyCode(), down);
        return null;
    }

    private static @Nullable KeyBinding keybind(Minecraft mc, String description) {
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            if (binding.getKeyDescription().equals(description)) return binding;
        }
        return null;
    }

    private static void rebind(KeyBinding binding, int code) {
        binding.setKeyCode(code);
        KeyBinding.resetKeyBindingArrayAndHash();
    }

    private static void clickAt(Minecraft mc, GuiScreen screen, int x, int y) {
        input(screen).angelica$mouseClicked(x, y, 0);
        final GuiScreen after = mc.currentScreen;
        if (after != null) input(after).angelica$mouseMovedOrUp(x, y, 0);
    }

    private static GuiScreenInputAccessor input(GuiScreen screen) {
        return (GuiScreenInputAccessor) screen;
    }

    private static List<Target> targets(GuiScreen screen) {
        final List<Target> out = new ArrayList<>();
        for (GuiButton button : input(screen).angelica$getButtonList()) {
            if (button.visible && button.enabled) out.add(new Target(button.displayString, button.xPosition + button.width / 2, button.yPosition + button.height / 2, -1));
        }
        for (Element element : elementsOf(screen, Element.class)) {
            if (element instanceof FlatButtonWidget button) {
                if (button.isVisible() && button.isEnabled()) out.add(new Target(button.getLabel(), button.getDim().getCenterX(), button.getDim().getCenterY(), -1));
            } else if (element instanceof ControlElement<?> control && control.getOption().isAvailable()) {
                out.add(new Target(control.getOption().getName(), control.getDimensions().getCenterX(), control.getDimensions().getCenterY(), -1));
            }
        }
        return out;
    }

    private static <T> List<T> elementsOf(GuiScreen screen, Class<T> type) {
        final List<T> out = new ArrayList<>();
        if (screen instanceof ScrollableGuiScreen scrollable) {
            for (Element child : scrollable.children()) gather(child, type, out);
        }
        return out;
    }

    private static <T> void gather(Element element, Class<T> type, List<T> out) {
        if (type.isInstance(element)) out.add(type.cast(element));
        if (element instanceof ParentElement parent) {
            for (Element child : parent.children()) gather(child, type, out);
        }
    }

    private static @Nullable Target packRow(ShaderPackScreen screen, Target target) {
        final ShaderPackSelectionList list = screen.getShaderPackList();
        list.scrollToIndex(target.row());
        final int x = list.left + list.width / 2;
        int first = -1, last = -1;
        for (int y = list.top; y < list.bottom; y++) {
            if (list.func_148124_c(x, y) != target.row()) continue;
            if (first < 0) first = y;
            last = y;
        }
        return first < 0 ? null : new Target(target.text(), x, (first + last) / 2, target.row());
    }

    private static @Nullable GuiSlot onlyList(GuiScreen screen) {
        GuiSlot found = null;
        for (Class<?> type = screen.getClass(); type != GuiScreen.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!GuiSlot.class.isAssignableFrom(field.getType())) continue;
                try {
                    field.setAccessible(true);
                    final GuiSlot list = (GuiSlot) field.get(screen);
                    if (list == null) continue;
                    if (found != null) return null;
                    found = list;
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return found;
    }

    private static String candidates(GuiScreen screen) {
        final List<String> names = new ArrayList<>();
        for (Target target : targets(screen)) names.add("'" + visible(target.text()) + "'");
        return String.join(", ", names);
    }

    private FlybyGui() {}
}
