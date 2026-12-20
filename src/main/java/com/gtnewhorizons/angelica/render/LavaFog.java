package com.gtnewhorizons.angelica.render;

import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import jss.notfine.core.Settings;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.potion.Potion;
import org.lwjgl.opengl.GL11;

public final class LavaFog {
    private static boolean applied;
    private static float previousStart, previousEnd;

    private LavaFog() {}

    // Leaves GL_FOG_DENSITY at vanilla's value: some shader packs compute lava fog from it
    public static void apply(EntityLivingBase viewEntity) {
        if (!IrisShaderProviderHolder.isActive() && !(boolean) Settings.MODERN_LAVA_FOG.option.getStore()) return;

        previousStart = GLSMFog.getFogState().getStart();
        previousEnd = GLSMFog.getFogState().getEnd();
        applied = true;

        final boolean fireResistant = viewEntity.isPotionActive(Potion.fireResistance);
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GLSMFog.glFogf(GL11.GL_FOG_START, fireResistant ? 0.0F : 0.25F);
        GLSMFog.glFogf(GL11.GL_FOG_END, fireResistant ? 5.0F : 1.0F);
    }

    // Exponential fog never sets distances, but chunk culling reads the end in every mode
    public static void restoreDistances() {
        if (!applied) return;

        applied = false;
        GLSMFog.glFogf(GL11.GL_FOG_START, previousStart);
        GLSMFog.glFogf(GL11.GL_FOG_END, previousEnd);
    }

    static boolean isApplied() {
        return applied;
    }
}
