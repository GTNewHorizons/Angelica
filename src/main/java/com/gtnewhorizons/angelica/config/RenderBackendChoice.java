package com.gtnewhorizons.angelica.config;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import me.jellysquid.mods.sodium.client.gui.options.named.NamedState;

public enum RenderBackendChoice implements NamedState {
    OPENGL (BackendOptions.Choice.OPENGL,  "options.angelica.renderer.backend.opengl"),
    SDL_GPU(BackendOptions.Choice.SDL_GPU, "options.angelica.renderer.backend.sdl_gpu"),
    VULKAN (BackendOptions.Choice.VULKAN,  "options.angelica.renderer.backend.vulkan");

    private final BackendOptions.Choice backend;
    private final String key;

    RenderBackendChoice(BackendOptions.Choice backend, String key) {
        this.backend = backend;
        this.key = key;
    }

    @Override
    public String getKey() {
        return key;
    }

    public BackendOptions.Choice backend() {
        return backend;
    }
}
