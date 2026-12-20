package com.gtnewhorizons.angelica.spirv.link;

public record UniformMemberInfo(
    int offset, int size, int arrayStride,
    int vectorSize, int columns, int baseType, int arrayLen
) {
    public UniformMemberInfo element(int i) {
        return new UniformMemberInfo(offset + i * arrayStride, size - i * arrayStride, arrayStride,
            vectorSize, columns, baseType, arrayLen - i);
    }
}
