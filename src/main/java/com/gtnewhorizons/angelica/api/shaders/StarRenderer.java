package com.gtnewhorizons.angelica.api.shaders;

import jss.notfine.render.RenderStars;

public final class StarRenderer {
    private StarRenderer() {}

    /** Replace star geometry generation. Rebuild the star display list after a change. */
    public static Runnable set(Runnable renderer) {
        return RenderStars.setRenderer(renderer);
    }
}
