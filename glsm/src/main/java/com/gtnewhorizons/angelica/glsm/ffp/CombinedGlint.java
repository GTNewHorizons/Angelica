package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

public final class CombinedGlint {
    private static final Matrix4f savedMatrix = new Matrix4f();
    private static final Matrix4f inverse = new Matrix4f();
    private static final Matrix4f relative = new Matrix4f();
    private static boolean active;
    private static boolean replaceAlpha;

    private CombinedGlint() {}

    public static boolean isActive() {
        return active;
    }

    public static boolean replacesAlpha() {
        return active && replaceAlpha;
    }

    public static boolean begin(Matrix4fc secondTextureMatrix) {
        if (active || GLSMPrograms.getActiveProgram() != 0 || GLSMLighting.getLightingState().isEnabled() || GLSMCurrentAttribs.getColorSumState().isEnabled() || !GLSMEnable.glIsEnabled(GL11.GL_BLEND)) return false;
        final var blend = GLSMBlend.getBlendState();
        final boolean lastAlpha = blend.getSrcAlpha() == GL11.GL_ONE && blend.getDstAlpha() == GL11.GL_ZERO && blend.getEquationAlpha() == GL14.GL_FUNC_ADD;
        final boolean preserveAlpha = blend.getSrcAlpha() == GL11.GL_ZERO && blend.getDstAlpha() == GL11.GL_ONE && (blend.getEquationAlpha() == GL14.GL_FUNC_ADD || blend.getEquationAlpha() == GL14.GL_FUNC_REVERSE_SUBTRACT);
        if (blend.getSrcRgb() != GL11.GL_SRC_COLOR || blend.getDstRgb() != GL11.GL_ONE
            || (!lastAlpha && !preserveAlpha && (blend.getSrcAlpha() != GL11.GL_SRC_COLOR || blend.getDstAlpha() != GL11.GL_ONE || blend.getEquationAlpha() != blend.getEquationRgb()))
            || (blend.getEquationRgb() != GL14.GL_FUNC_ADD && blend.getEquationRgb() != GL14.GL_FUNC_REVERSE_SUBTRACT)) return false;
        final var textures = GLSMTextures.getTextures();
        if (!textures.getTextureUnitStates(0).isEnabled() || textures.getTextureUnitBindings(0).getBindingAt(TextureTargets.TEXTURE_2D) == 0 || textures.getTexEnvState(0).mode != GL11.GL_MODULATE) return false;
        if (textures.getTextureUnitStates(1).isEnabled() && textures.getTextureUnitBindings(1).getBindingAt(TextureTargets.TEXTURE_2D) != 0 && textures.getTexEnvState(1).mode != GL11.GL_MODULATE) return false;
        for (int unit = 2; unit < 4; unit++) {
            if (textures.getTextureUnitStates(unit).isEnabled() && textures.getTextureUnitBindings(unit).getBindingAt(TextureTargets.TEXTURE_2D) != 0) return false;
        }
        inverse.set(textures.getTextureUnitMatrix(0)).invert();
        relative.set(secondTextureMatrix).mul(inverse);
        if (!relative.isFinite()) return false;
        savedMatrix.set(textures.getTextureUnitMatrix(3));
        GLSMMatrices.setTextureMatrix(3, relative);
        replaceAlpha = lastAlpha;
        active = true;
        return true;
    }

    public static void end() {
        if (!active) return;
        active = false;
        GLSMMatrices.setTextureMatrix(3, savedMatrix);
    }
}
