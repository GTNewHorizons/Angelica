package com.gtnewhorizons.angelica.glsm.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FogStateTest {

    private static final float EPS = 1.0e-5f;

    // (3, 0, -4): radial distance 5, planar distance 4
    private static float amount(int mode, int distanceMode) {
        final FogState fog = new FogState();
        fog.setFogMode(mode);
        fog.setFogDistanceMode(distanceMode);
        fog.setStart(2.0f);
        fog.setEnd(6.0f);
        fog.setDensity(0.1f);
        return fog.amount(3.0f, 0.0f, -4.0f);
    }

    @Test
    void amountFollowsModeAndDistance() {
        assertEquals(0.75f, amount(GL11.GL_LINEAR, FogState.DISTANCE_EYE_RADIAL), EPS);
        assertEquals(0.5f, amount(GL11.GL_LINEAR, FogState.DISTANCE_EYE_PLANE_ABS), EPS);
        assertEquals(0.0f, amount(GL11.GL_LINEAR, FogState.DISTANCE_EYE_PLANE), EPS);
        assertEquals((float) (1.0 - Math.exp(-0.5)), amount(GL11.GL_EXP, FogState.DISTANCE_EYE_RADIAL), EPS);
        assertEquals((float) (1.0 - Math.exp(-0.25)), amount(GL11.GL_EXP2, FogState.DISTANCE_EYE_RADIAL), EPS);
    }
}
