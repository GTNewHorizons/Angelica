package com.gtnewhorizons.angelica.vulkan.frame;

public final class RecorderCounters {

    public static final int SUBMITS = 0;
    public static final int RENDER_PASSES = 1;
    public static final int UPLOADS = 2;
    public static final int UPLOAD_BYTES = 3;
    public static final int COUNT = 4;

    private final long[] open = new long[COUNT];
    private final long[] published = new long[COUNT];

    public void add(int counter, long n) {
        open[counter] += n;
    }

    public void upload(long bytes) {
        open[UPLOADS]++;
        open[UPLOAD_BYTES] += bytes;
    }

    synchronized void publish() {
        for (int i = 0; i < COUNT; i++) {
            published[i] += open[i];
            open[i] = 0L;
        }
    }

    synchronized void takeInto(long[] out) {
        for (int i = 0; i < COUNT; i++) {
            out[i] += published[i];
            published[i] = 0L;
        }
    }
}
