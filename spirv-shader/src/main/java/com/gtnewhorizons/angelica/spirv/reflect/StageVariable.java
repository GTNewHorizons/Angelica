package com.gtnewhorizons.angelica.spirv.reflect;

public record StageVariable(String name, int location, int locationCount, int binaryOffset, boolean patch, int vecSize, int baseType) {
    public static final int NO_BINARY_OFFSET = -1;
}
