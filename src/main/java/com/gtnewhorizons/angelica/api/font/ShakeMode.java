package com.gtnewhorizons.angelica.api.font;

public enum ShakeMode {

    EACH("each"),
    SYNC("sync");

    public final String id;

    ShakeMode(String id) {
        this.id = id;
    }

    /**
     * Returns the mode written as {@code id}, or null when the name is unknown.
     */
    public static ShakeMode byId(String id) {
        for (ShakeMode mode : values()) {
            if (mode.id.equals(id)) return mode;
        }
        return null;
    }
}
