package com.gtnewhorizons.angelica.gpu.texture;

public final class PackState {
    public static final PackState TIGHT = new PackState();
    static {
        TIGHT.alignment = 1;
    }

    public int alignment = 4;
    public int rowLength;
    public int skipPixels;
    public int skipRows;
    public boolean swapBytes;
}
