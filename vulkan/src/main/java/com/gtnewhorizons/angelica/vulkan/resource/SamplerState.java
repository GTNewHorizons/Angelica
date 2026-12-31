package com.gtnewhorizons.angelica.vulkan.resource;

import org.lwjgl.opengl.GL11;

public final class SamplerState {

    public int minFilter = GL11.GL_NEAREST_MIPMAP_LINEAR;
    public int magFilter = GL11.GL_LINEAR;
    public int wrapS = GL11.GL_REPEAT;
    public int wrapT = GL11.GL_REPEAT;
    public int wrapR = GL11.GL_REPEAT;
    public float minLod = -1000.0f;
    public float maxLod = 1000.0f;
    public float lodBias;
    public float maxAnisotropy = 1.0f;
    public int compareMode = GL11.GL_NONE;
    public int compareFunc = GL11.GL_LEQUAL;
    public final float[] borderFloats = new float[4];

    public SamplerState border(float r, float g, float b, float a) {
        borderFloats[0] = r;
        borderFloats[1] = g;
        borderFloats[2] = b;
        borderFloats[3] = a;
        return this;
    }
}
