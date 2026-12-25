package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizons.angelica.gpu.display.BackendDrawable;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;

/**
 * Drawable for the SDL GPU backend.
 */
public final class SDLDrawable extends BackendDrawable {

    @Override
    public boolean isCurrent() {
        return SDLGPUGate.isActive();
    }
}
