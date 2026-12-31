package com.gtnewhorizons.angelica.vulkan.frame;

public final class FrameAccess {

    private FrameAccess() {}

    public static RecordingUses uses(RecordingEpochs epochs) {
        return new RecordingUses(epochs);
    }
}
