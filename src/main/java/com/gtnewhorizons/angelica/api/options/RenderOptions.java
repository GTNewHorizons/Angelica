package com.gtnewhorizons.angelica.api.options;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.hudcaching.HUDCaching;
import com.gtnewhorizons.angelica.proxy.ClientProxy;

public final class RenderOptions {
    private static boolean mipmapLevelsVisible = true;
    private static boolean itemLimiterEnabled = true;

    private RenderOptions() {}

    public static boolean isHudCachingActive() {
        return AngelicaConfig.hudCachingActive;
    }

    public static boolean isRenderingHudCache() {
        return HUDCaching.renderingCacheOverride;
    }

    public static boolean dynamicItemRenderDistance() {
        return AngelicaConfig.dynamicItemRenderDistance;
    }

    /** Changes the live option. Restore the returned value before options are saved. */
    public static boolean setEntityCulling(boolean enabled) {
        final var options = ClientProxy.options().performance;
        final boolean previous = options.useEntityCulling;
        options.useEntityCulling = enabled;
        return previous;
    }

    public static boolean setParticleCulling(boolean enabled) {
        final var options = ClientProxy.options().advanced;
        final boolean previous = options.useParticleCulling;
        options.useParticleCulling = enabled;
        return previous;
    }

    /** Set before constructing the quality page. */
    public static void setMipmapLevelsVisible(boolean visible) {
        mipmapLevelsVisible = visible;
    }

    public static boolean isMipmapLevelsVisible() {
        return mipmapLevelsVisible;
    }

    /** Disable to apply droppedItemLimit elsewhere. */
    public static void setItemLimiterEnabled(boolean enabled) {
        itemLimiterEnabled = enabled;
    }

    public static boolean isItemLimiterEnabled() {
        return itemLimiterEnabled;
    }
}
