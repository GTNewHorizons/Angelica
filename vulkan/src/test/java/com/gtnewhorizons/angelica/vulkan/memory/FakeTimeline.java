package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;

public final class FakeTimeline implements TimelineView {

    public long completed;

    @Override
    public long completed() {
        return completed;
    }
}
