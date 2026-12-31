package org.lwjglx.opengl;

public class DrawableGL implements Drawable {

    protected ContextGL context;

    protected DrawableGL(ContextGL context) {
        this.context = context;
    }

    public ContextGL createSharedContext() {
        throw new UnsupportedOperationException("there is no GL context to share");
    }

    @Override
    public boolean isCurrent() {
        if (context == null) throw new IllegalStateException("The Drawable has no context available.");
        return true;
    }
}
