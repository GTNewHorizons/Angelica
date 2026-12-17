package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class GLSMGlStateServiceTest {

    private int texture;

    @BeforeEach
    void activateUnit3() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + 3);
    }

    @AfterEach
    void cleanup() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + 14);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        if (texture != 0) {
            GLSMTextures.glDeleteTextures(texture);
            texture = 0;
        }
    }

    @Test
    void activateTextureUnitReturnsPreviousUnitAsEnum() {
        assertEquals(GL13.GL_TEXTURE0 + 3, GLSMGlStateService.INSTANCE.activateTextureUnit(GL13.GL_TEXTURE0 + 15));
        assertEquals(15, GLSMTextures.getActiveTextureUnit());
    }

    @Test
    void bindTextureTakesUnitIndexAndRestoresActiveUnit() {
        texture = GLSMTextures.glGenTextures();
        GLSMGlStateService.INSTANCE.bindTexture(14, GL11.GL_TEXTURE_2D, texture);
        assertEquals(3, GLSMTextures.getActiveTextureUnit());
        assertEquals(texture, GLSMTextures.getBoundTextureForServerState(14));
    }
}
