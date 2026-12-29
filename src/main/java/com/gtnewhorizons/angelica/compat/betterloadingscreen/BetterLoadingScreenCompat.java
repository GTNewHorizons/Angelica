package com.gtnewhorizons.angelica.compat.betterloadingscreen;

import alexiil.mods.load.ProgressDisplayer;
import com.gtnewhorizons.angelica.compat.ModStatus;

public final class BetterLoadingScreenCompat {
    private static boolean failed;

    private BetterLoadingScreenCompat() {}

    public static void show(String text, String program, float percent) {
        if (failed) return;
        try {
            ProgressDisplayer.displayProgress(text, percent, program, percent);
        } catch (LinkageError e) {
            failed = true;
            ModStatus.LOGGER.info("Shader progress is not shown: that needs Better Loading Screen 1.7.13 or newer");
        } catch (Exception e) {
            failed = true;
            ModStatus.LOGGER.warn("Failed to report progress to Better Loading Screen", e);
        }
    }
}
