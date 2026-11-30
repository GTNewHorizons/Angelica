package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.embeddedt.embeddium.impl.gl.state.GlStateService;
import org.lwjgl.opengl.GL13;

public final class GLSMGlStateService implements GlStateService {
    public static final GLSMGlStateService INSTANCE = new GLSMGlStateService();

    private GLSMGlStateService() {
    }

    @Override
    public int activateTextureUnit(int unit) {
        final int previous = GLSMTextures.getActiveTextureUnit();
        GLSMTextures.glActiveTexture(unit);
        return GL13.GL_TEXTURE0 + previous;
    }

    @Override
    public void bindTexture(int unit, int target, int texture) {
        final int previous = activateTextureUnit(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(target, texture);
        GLSMTextures.glActiveTexture(previous);
    }

    @Override
    public void deleteTexture(int texture) {
        GLSMTextures.glDeleteTextures(texture);
    }
}
