package com.gtnewhorizons.angelica.api.weather;

import com.gtnewhorizons.angelica.render.WeatherRenderer;
import net.minecraft.client.multiplayer.WorldClient;

@FunctionalInterface
public interface WeatherColumnFilter {

    /**
     * Called once per vanilla layer when its instance buffer is rebuilt. Return the supplied
     * sink unchanged or wrap its column calls. The layer is already open.
     */
    WeatherColumnSink wrap(WeatherColumnSink sink, WorldClient world, boolean rain, float partialTicks);

    /** Install on the render thread. Pass null to remove. Returns the previous filter. */
    static WeatherColumnFilter set(WeatherColumnFilter filter) {
        return WeatherRenderer.setColumnFilter(filter);
    }
}
