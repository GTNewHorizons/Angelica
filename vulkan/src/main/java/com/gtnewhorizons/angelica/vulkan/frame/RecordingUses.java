package com.gtnewhorizons.angelica.vulkan.frame;

public final class RecordingUses {

    private final RecordingEpochs epochs;

    RecordingUses(RecordingEpochs epochs) {
        this.epochs = epochs;
    }

    public boolean read(TrackedVersion v) {
        return markInFrame(v, false);
    }

    public boolean write(TrackedVersion v) {
        return markInFrame(v, true);
    }

    private boolean markInFrame(TrackedVersion v, boolean write) {
        final long e = epochs.begin();
        final Use own = own(v);
        if (own != null && own.frameUse == e && (!write || own.frameWrite == e)) return true;
        synchronized (v) {
            final Use u = mark(v, own, e, write);
            if (u == null) return false;
            u.frameUse = e;
            if (write) u.frameWrite = e;
            return true;
        }
    }

    public boolean markInUploads(TrackedVersion v, boolean write) {
        final long e = epochs.begin();
        final Use own = own(v);
        if (own != null && own.use == e && (!write || own.writeUse == e)) return true;
        synchronized (v) {
            return mark(v, own, e, write) != null;
        }
    }

    public boolean readReplaced(TrackedVersion v) {
        final long e = epochs.begin();
        synchronized (v) {
            final Use own = own(v);
            if (v.retired && (own == null || own.use != e)) {
                if (v.retirement == null || !v.retirement.tryHold()) return false;
                epochs.park(e, v.retirement);
            }
            link(v, own, e, false).frameUse = e;
            return true;
        }
    }

    public boolean usedInFrame(TrackedVersion v) {
        final long open = epochs.openEpoch();
        final Use own = open == 0L ? null : own(v);
        return own != null && own.frameUse == open;
    }

    public boolean writtenElsewhere(TrackedVersion v) {
        synchronized (v) {
            for (Use u = v.uses; u != null; u = u.next) {
                if (u.owner != epochs && u.writeUse != 0L && u.writeUse == u.owner.openEpoch()) return true;
            }
            return false;
        }
    }

    long openWrite(TrackedVersion v) {
        synchronized (v) {
            final Use own = own(v);
            return own != null && own.writeUse == epochs.openEpoch() ? own.writeUse : 0L;
        }
    }

    private Use own(TrackedVersion v) {
        Use u = v.uses;
        while (u != null && u.owner != epochs) {
            u = u.next;
        }
        return u;
    }

    private Use mark(TrackedVersion v, Use own, long e, boolean write) {
        if (v.retired && (own == null || own.use != e)) return null;
        return link(v, own, e, write);
    }

    private Use link(TrackedVersion v, Use own, long e, boolean write) {
        unlinkReleased(v);
        Use u = own;
        if (u == null) {
            u = new Use(epochs);
            u.next = v.uses;
            v.uses = u;
        }
        if (u.use != e) {
            v.lastUse = Math.max(v.lastUse, epochs.resolve(u.use));
            u.use = e;
        }
        if (write && u.writeUse != e) {
            v.lastWrite = Math.max(v.lastWrite, epochs.resolve(u.writeUse));
            u.writeUse = e;
        }
        return u;
    }

    private static void unlinkReleased(TrackedVersion v) {
        Use prev = null;
        for (Use u = v.uses; u != null; u = u.next) {
            if (!u.owner.isReleased()) {
                prev = u;
                continue;
            }
            v.lastUse = Math.max(v.lastUse, u.owner.resolve(u.use));
            v.lastWrite = Math.max(v.lastWrite, u.owner.resolve(u.writeUse));
            if (prev == null) v.uses = u.next;
            else prev.next = u.next;
        }
    }
}
