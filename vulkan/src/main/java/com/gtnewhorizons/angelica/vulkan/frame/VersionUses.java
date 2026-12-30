package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;

public final class VersionUses {

    private VersionUses() {}

    public static void read(TrackedVersion v, UseState out) {
        out.clear();
        synchronized (v) {
            long lastUse = v.lastUse;
            long lastWrite = v.lastWrite;
            for (Use u = v.uses; u != null; u = u.next) {
                final long open = u.owner.openEpoch();
                if (u.use == open) {
                    out.used = true;
                    out.usedByFrame |= u.frameUse == open;
                    out.writtenByFrame |= u.frameWrite == open;
                    out.pendingWrite |= u.writeUse == open;
                } else {
                    lastUse = Math.max(lastUse, u.owner.resolve(u.use));
                }
                if (u.writeUse != open) lastWrite = Math.max(lastWrite, u.owner.resolve(u.writeUse));
            }
            out.lastUse = lastUse;
            out.lastWrite = lastWrite;
        }
    }

    public static boolean isUsed(TrackedVersion v) {
        synchronized (v) {
            if (v.lastUse != 0L) return true;
            for (Use u = v.uses; u != null; u = u.next) {
                if (u.use == u.owner.openEpoch() || u.owner.resolve(u.use) != 0L) return true;
            }
            return false;
        }
    }

    public static boolean pin(TrackedVersion v) {
        synchronized (v) {
            if (v.retired) return v.retirement != null && v.retirement.tryHold();
            v.pins++;
            return true;
        }
    }

    public static void unpin(TrackedVersion v) {
        synchronized (v) {
            if (!v.retired) {
                v.pins--;
                return;
            }
        }
        v.retirement.submitted(0L);
    }

    public static void retire(TrackedVersion v, DeferredDestroyQueue queue, Destroyable destroyable) {
        Retirement waiting = null;
        long point;
        synchronized (v) {
            if (v.retired) throw new IllegalStateException("version " + v.serial + " retired twice");
            v.retired = true;
            point = v.lastUse;
            if (v.pins > 0) {
                waiting = new Retirement(queue, destroyable);
                v.retirement = waiting;
                for (int i = 0; i < v.pins; i++) {
                    waiting.hold();
                }
            }
            for (Use u = v.uses; u != null; u = u.next) {
                if (u.use == u.owner.openEpoch()) {
                    if (waiting == null) {
                        waiting = new Retirement(queue, destroyable);
                        v.retirement = waiting;
                    }
                    waiting.hold();
                    if (u.owner.park(u.use, waiting)) continue;
                    waiting.submitted(0L);
                }
                point = Math.max(point, u.owner.resolve(u.use));
            }
        }
        if (waiting == null) queue.retire(point, destroyable);
        else waiting.submitted(point);
    }
}
