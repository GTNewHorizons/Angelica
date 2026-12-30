package com.gtnewhorizons.angelica.vulkan.frame;

public final class UseState {

    public boolean used;
    public boolean usedByFrame;
    public boolean writtenByFrame;
    public boolean pendingWrite;
    public long lastUse;
    public long lastWrite;

    public void clear() {
        used = false;
        usedByFrame = false;
        writtenByFrame = false;
        pendingWrite = false;
        lastUse = 0L;
        lastWrite = 0L;
    }
}
