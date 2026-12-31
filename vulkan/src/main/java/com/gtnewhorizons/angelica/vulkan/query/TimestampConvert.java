package com.gtnewhorizons.angelica.vulkan.query;

record TimestampConvert(long mask, double periodNanos) {

    static TimestampConvert of(int validBits, float periodNanos) {
        return new TimestampConvert(validBits >= 64 ? -1L : (1L << validBits) - 1L, periodNanos);
    }

    boolean supported() {
        return mask != 0L;
    }

    long nanos(long ticks) {
        return (long) ((ticks & mask) * periodNanos);
    }
}
