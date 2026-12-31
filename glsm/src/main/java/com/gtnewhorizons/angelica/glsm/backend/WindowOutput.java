package com.gtnewhorizons.angelica.glsm.backend;

public interface WindowOutput {

    boolean busy();

    void present(int texture, int width, int height, int windowWidth, int windowHeight);

    boolean setVsync(boolean vsync);

    void close();
}
