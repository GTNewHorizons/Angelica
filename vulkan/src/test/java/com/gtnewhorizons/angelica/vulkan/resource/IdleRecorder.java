package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.frame.FrameAccess;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public final class IdleRecorder {

    private IdleRecorder() {}

    public static Recorder create() {
        final Recorder recorder = Reflect.allocate(Recorder.class);
        Reflect.set(recorder, "requested", new AtomicBoolean());
        Reflect.set(recorder, "layers", new ArrayList<>());
        final RecordingEpochs epochs = new RecordingEpochs();
        Reflect.set(recorder, "epochs", epochs);
        Reflect.set(recorder, "uses", FrameAccess.uses(epochs));
        Reflect.set(recorder, "counters", new RecorderCounters());
        return recorder;
    }
}
