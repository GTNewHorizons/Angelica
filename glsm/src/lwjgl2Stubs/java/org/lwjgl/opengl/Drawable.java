package org.lwjgl.opengl;

public interface Drawable {

    boolean isCurrent();

    void makeCurrent();

    void releaseContext();
}
