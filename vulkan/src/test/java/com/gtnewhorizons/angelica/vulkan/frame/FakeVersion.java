package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;

import java.util.concurrent.atomic.AtomicInteger;

final class FakeVersion extends TrackedVersion implements Destroyable {

    final AtomicInteger destroys = new AtomicInteger();

    @Override
    public void destroy() {
        destroys.incrementAndGet();
    }

    boolean destroyed() {
        return destroys.get() != 0;
    }

    UseState state() {
        final UseState out = new UseState();
        VersionUses.read(this, out);
        return out;
    }

    int nodes() {
        int n = 0;
        for (Use u = uses; u != null; u = u.next) {
            n++;
        }
        return n;
    }
}
