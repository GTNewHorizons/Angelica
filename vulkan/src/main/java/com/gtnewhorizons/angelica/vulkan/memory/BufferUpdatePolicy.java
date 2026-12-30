package com.gtnewhorizons.angelica.vulkan.memory;

public final class BufferUpdatePolicy {

    private BufferUpdatePolicy() {}

    public enum Path {
        MAPPED_WRITE, HOISTED_COPY, RENAME, HOISTED_COPY_AFTER_SUBMITS, INLINE_COPY
    }

    public static final class Inputs {
        public boolean mapped;
        public boolean undefined;
        public boolean mutable;
        public long size;
        public boolean used;
        public boolean referenced;
        public boolean busy;
        public boolean cpuSource;
        public boolean sourceWritten;
    }

    public static Path choose(Inputs in, long n) {
        if (!in.cpuSource && in.sourceWritten) return Path.INLINE_COPY;
        if (in.mapped && in.cpuSource && (in.undefined || !in.used && !in.busy)) return Path.MAPPED_WRITE;
        if (!in.referenced && !in.busy) return Path.HOISTED_COPY;
        if (in.mutable && n == in.size) return Path.RENAME;
        return in.referenced ? Path.INLINE_COPY : Path.HOISTED_COPY_AFTER_SUBMITS;
    }
}
