package net.coderbot.iris.gui;

import com.google.common.base.Throwables;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gui.screen.ShaderLoadFailedScreen;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Holds chat components, not translated text: packs first load before the language files do. */
public record ShaderLoadFailure(String pack, @Nullable String file, IChatComponent reason) {
    private static ShaderLoadFailure last;
    private static boolean unannounced;
    private static boolean screenRequested;
    private static final List<IChatComponent> notices = new ArrayList<>();
    private static boolean noDistantHorizonsReported;

    public static void report(String pack, Throwable error) {
        report(of(pack, error));
    }

    public static void report(String pack, String reasonKey) {
        report(new ShaderLoadFailure(pack, null, new ChatComponentTranslation(reasonKey)));
    }

    private static void report(ShaderLoadFailure failure) {
        last = failure;
        unannounced = true;
    }

    public static void reportMissingFeatures(String pack, List<String> features) {
        addNotice(new ChatComponentTranslation("iris.shaders.missingFeatures", pack, String.join(", ", features)));
    }

    public static void reportNoDistantHorizons(String pack) {
        if (noDistantHorizonsReported) return;
        noDistantHorizonsReported = true;
        addNotice(new ChatComponentTranslation("iris.shaders.noDistantHorizons", pack));
    }

    private static void addNotice(IChatComponent notice) {
        notice.getChatStyle().setColor(EnumChatFormatting.YELLOW);
        notices.add(notice);
    }

    public static void clear() {
        resolved();
        notices.clear();
        noDistantHorizonsReported = false;
    }

    public static void resolved() {
        last = null;
        unannounced = false;
        screenRequested = false;
    }

    static ShaderLoadFailure of(String pack, Throwable error) {
        String file = null;
        for (Throwable cause : Throwables.getCausalChain(error)) {
            if (cause instanceof ShaderCompileException e) file = e.getFile();
            else if (cause instanceof GlShader.CompileException e) file = e.getShaderName();
            else if (cause instanceof GlProgram.LinkException e && file == null) file = e.getProgramName();
        }
        final Throwable root = Throwables.getRootCause(error);
        final String message = switch (root) {
            case ShaderCompileException e -> e.getLog();
            case GlShader.CompileException e -> e.getLog();
            case GlProgram.LinkException e -> e.getLog();
            default -> root.getMessage();
        };
        return new ShaderLoadFailure(pack, file, new ChatComponentText(message == null || message.isBlank() ? root.getClass().getName() : message.strip()));
    }

    public static void onClientTick(Minecraft mc) {
        if (screenRequested || unannounced && mc.currentScreen instanceof ShaderPackScreen) {
            mc.displayGuiScreen(openOver(mc.currentScreen));
        }
        if (mc.thePlayer == null) return;
        if (unannounced) {
            unannounced = false;
            mc.thePlayer.addChatMessage(last.chatLine());
        }
        if (!notices.isEmpty()) {
            notices.forEach(mc.thePlayer::addChatMessage);
            notices.clear();
        }
    }

    public static GuiScreen screenOver(GuiScreen parent) {
        return unannounced ? openOver(parent) : parent;
    }

    private static GuiScreen openOver(GuiScreen parent) {
        unannounced = false;
        screenRequested = false;
        return new ShaderLoadFailedScreen(parent, last);
    }

    /** Opens on the next tick, because GuiChat closes itself after running a command. */
    public static boolean requestScreen() {
        screenRequested = last != null;
        return screenRequested;
    }

    public IChatComponent summary() {
        return file != null ? new ChatComponentTranslation("iris.shaders.loadFailed.file", file) : reason;
    }

    private IChatComponent chatLine() {
        final IChatComponent details = new ChatComponentTranslation("iris.shaders.loadFailed.details");
        details.getChatStyle().setColor(EnumChatFormatting.WHITE).setUnderlined(true).setChatClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/angelica shaders error"));
        final IChatComponent line = new ChatComponentTranslation("iris.shaders.loadFailed", pack, summary());
        line.getChatStyle().setColor(EnumChatFormatting.RED);
        return line.appendText(" ").appendSibling(details);
    }
}
