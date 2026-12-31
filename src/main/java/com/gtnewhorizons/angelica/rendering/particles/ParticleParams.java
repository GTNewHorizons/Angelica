package com.gtnewhorizons.angelica.rendering.particles;

import com.gtnewhorizons.angelica.api.particles.ParticleRendering.Center;

public final class ParticleParams implements Center {

    public float centerX;
    public float centerY;
    public float centerZ;
    public float half;
    public float u0;
    public float v0;
    public float u1;
    public float v1;
    public int colorABGR;
    public int brightness;
    public int packedIds;

    @Override
    public void set(double x, double y, double z) {
        centerX = (float) x;
        centerY = (float) y;
        centerZ = (float) z;
    }
}
