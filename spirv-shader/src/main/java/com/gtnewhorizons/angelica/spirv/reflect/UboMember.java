package com.gtnewhorizons.angelica.spirv.reflect;

public record UboMember(
    String name, int offset, int size, int arrayStride,
    int vectorSize, int columns, int baseType, int arrayLen
) {}
