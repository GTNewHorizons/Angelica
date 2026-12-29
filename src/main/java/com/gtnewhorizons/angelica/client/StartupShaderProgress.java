package com.gtnewhorizons.angelica.client;

import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.compat.betterloadingscreen.BetterLoadingScreenCompat;
import cpw.mods.fml.common.ProgressManager;
import net.minecraft.client.resources.I18n;
import org.apache.commons.lang3.StringUtils;

public final class StartupShaderProgress {
    // Not translated: Forge's splash font throws on non-ASCII characters
    private static final String PACK_TITLE = "Shader pack";
    private static final String TITLE = "Compiling shaders";

    private static Thread owner;
    private static String pack;
    private static ProgressManager.ProgressBar packBar;
    private static ProgressManager.ProgressBar bar;

    private StartupShaderProgress() {}

    public static void open(String packName) {
        owner = Thread.currentThread();
        pack = StringUtils.removeEnd(packName, ".zip");
        packBar = ProgressManager.push(PACK_TITLE, 1);
        packBar.step(pack);
    }

    public static boolean isOpen() {
        return Thread.currentThread() == owner;
    }

    public static void start(int programs) {
        if (!isOpen()) return;
        finishBar();
        bar = ProgressManager.push(TITLE, programs);
    }

    public static void program(String name) {
        if (!isOpen() || bar == null) return;
        if (bar.getStep() < bar.getSteps()) bar.step(name);
        if (ModStatus.isBetterLoadingScreenLoaded) BetterLoadingScreenCompat.show(I18n.format("options.iris.compilingShaderPack", pack), I18n.format("options.iris.compilingProgram", name), bar.getStep() / (float) bar.getSteps());
    }

    public static void close() {
        if (!isOpen()) return;
        finishBar();
        ProgressManager.pop(packBar);
        owner = null;
    }

    private static void finishBar() {
        if (bar == null) return;
        while (bar.getStep() < bar.getSteps()) bar.step("");
        ProgressManager.pop(bar);
        bar = null;
    }
}
