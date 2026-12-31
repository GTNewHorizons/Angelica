package com.gtnewhorizons.angelica.vulkan.query;

interface QueryBackend {

    int OCCLUSION = 0;
    int TIMESTAMP = 1;
    int TYPES = 2;

    long createPool(int type);

    void destroyPool(int type, long pool);

    void reset(long pool);

    boolean scopeOpen();

    long recordingEpoch();

    void begin(long pool, int index, boolean precise);

    void end(long pool, int index);

    void writeTimestamp(long pool, int index);

    boolean timesOnlyPasses();

    void writeTimeBetweenPasses(long pool, int index);

    int workRecorded();

    void read(long pool, int first, int count, long[] out);

    long submittedPoint(long epoch);

    boolean isComplete(long point);

    void waitFor(long point);

    void flush();

    void requestFlush();

    void serveRequests();

    void destroy();
}
