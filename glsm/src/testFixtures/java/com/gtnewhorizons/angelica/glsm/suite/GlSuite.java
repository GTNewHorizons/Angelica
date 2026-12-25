package com.gtnewhorizons.angelica.glsm.suite;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

@ExtendWith(KnownFailureExtension.class)
public abstract class GlSuite {

    private static GlBackend backend;

    protected final Tex tex = new Tex();
    protected final Buf buf = new Buf();
    protected final Programs programs = new Programs();
    protected final Draw draw = new Draw(tex, buf, programs);
    protected final Queries queries = new Queries();

    public static void setBackend(GlBackend started) {
        backend = started;
    }

    public static GlBackend backend() {
        return backend;
    }

    protected static void require(Need need) {
        assumeTrue(backend.has(need), () -> "the device has no " + need);
    }

    @AfterEach
    protected final void deleteObjects() {
        programs.delete();
        draw.delete();
        queries.delete();
        tex.delete();
        buf.delete();
    }
}
