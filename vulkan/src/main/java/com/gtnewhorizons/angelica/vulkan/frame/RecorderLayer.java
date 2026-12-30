package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;

public interface RecorderLayer extends Destroyable {

    default void rolled(RecordingEpochs epochs) {
        // Legitimate no-op: a layer where nothing belongs to a frame slot
    }

    default void abandoned(RecordingEpochs epochs) {
        // Legitimate no-op: a layer that keeps nothing per recorded command
    }
}
