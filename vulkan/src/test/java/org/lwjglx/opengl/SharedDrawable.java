package org.lwjglx.opengl;

public final class SharedDrawable extends DrawableGL {

    final Drawable drawable;

    public SharedDrawable(Drawable drawable) {
        super(((DrawableGL) drawable).createSharedContext());
        this.drawable = drawable;
    }

    @Override
    public ContextGL createSharedContext() {
        return ((DrawableGL) drawable).createSharedContext();
    }
}
