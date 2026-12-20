package com.gtnewhorizons.angelica.spirv.link;

public record UniformMemberInfo(
    int offset, int size, int arrayStride, boolean isVertex,
    int vectorSize, int columns, int baseType, int arrayLen
) {
    public UniformMemberInfo element(int i) {
        return new UniformMemberInfo(offset + i * arrayStride, size - i * arrayStride, arrayStride, isVertex,
            vectorSize, columns, baseType, arrayLen - i);
    }
}
