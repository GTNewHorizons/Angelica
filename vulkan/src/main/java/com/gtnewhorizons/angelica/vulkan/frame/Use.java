package com.gtnewhorizons.angelica.vulkan.frame;

final class Use {

    final RecordingEpochs owner;
    Use next;

    long frameUse;
    long frameWrite;
    long use;
    long writeUse;

    Use(RecordingEpochs owner) {
        this.owner = owner;
    }
}
