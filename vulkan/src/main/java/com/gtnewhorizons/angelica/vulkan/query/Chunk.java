package com.gtnewhorizons.angelica.vulkan.query;

final class Chunk {

    static final int SIZE = 256;

    final int id;
    final int type;
    final long pool;
    final QueryObject[] owner = new QueryObject[SIZE];
    final long[] epoch = new long[SIZE];
    final long[] point = new long[SIZE];
    final int[] next = new int[SIZE];
    int used;
    int submitted;

    Chunk(int id, int type, long pool) {
        this.id = id;
        this.type = type;
        this.pool = pool;
    }
}
