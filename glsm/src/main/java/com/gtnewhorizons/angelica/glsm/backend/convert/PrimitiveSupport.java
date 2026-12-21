package com.gtnewhorizons.angelica.glsm.backend.convert;

public final class PrimitiveSupport {
    public static final int LINE_LOOP = 1;
    public static final int TRIANGLE_FAN = 1 << 1;
    public static final int UNSIGNED_BYTE_INDICES = 1 << 2;
    public static final int UNALIGNED_INDEX_OFFSETS = 1 << 3;
    public static final int ANY_RESTART_INDEX = 1 << 4;
    public static final int ALL = LINE_LOOP | TRIANGLE_FAN | UNSIGNED_BYTE_INDICES | UNALIGNED_INDEX_OFFSETS | ANY_RESTART_INDEX;

    private PrimitiveSupport() {}
}
