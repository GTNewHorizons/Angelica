package org.lwjgl.opengl;

public final class Display {

    private static final Drawable DRAWABLE = new Drawable() {
        @Override public boolean isCurrent() {
            throw new UnsupportedOperationException("a headless Display has no context of its own");
        }

        @Override public void makeCurrent() {
            throw new UnsupportedOperationException("a headless Display has no context of its own");
        }

        @Override public void releaseContext() {
            throw new UnsupportedOperationException("a headless Display has no context of its own");
        }
    };

    private Display() {}

    public static void update(boolean processMessages) {
        // Legitimate no-op: there is no window.
    }

    public static Drawable getDrawable() {
        return DRAWABLE;
    }

    public static int getWidth() {
        return 64;
    }

    public static int getHeight() {
        return 64;
    }
}
