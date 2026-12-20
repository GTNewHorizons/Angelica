package com.gtnewhorizons.angelica.config;

import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import me.jellysquid.mods.sodium.client.gui.options.named.NamedState;

public enum MacVulkanDriverChoice implements NamedState {
    AUTO       (null,                               "options.angelica.renderer.macvulkan.choice.auto"),
    KOSMICKRISP(MacVulkanDriver.Driver.KOSMICKRISP, "options.angelica.renderer.macvulkan.choice.kosmickrisp"),
    MOLTENVK   (MacVulkanDriver.Driver.MOLTENVK,    "options.angelica.renderer.macvulkan.choice.moltenvk");

    private final MacVulkanDriver.Driver driver;
    private final String key;

    MacVulkanDriverChoice(MacVulkanDriver.Driver driver, String key) {
        this.driver = driver;
        this.key = key;
    }

    @Override
    public String getKey() {
        return key;
    }

    public MacVulkanDriver.Driver driver() { return driver; }

    public static MacVulkanDriverChoice of(MacVulkanDriver.Driver driver) {
        for (final MacVulkanDriverChoice choice : values()) {
            if (choice.driver == driver) return choice;
        }
        return AUTO;
    }
}
