package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GlsmRedirectAgent;
import com.gtnewhorizons.angelica.glsm.suite.GlBackend;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.KnownFailures;
import com.gtnewhorizons.angelica.glsm.suite.Need;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public final class GlsmSdlFrameExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

    private static final GlBackend BACKEND = new GlBackend() {
        @Override
        public void nextFrame() {
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
        }

        @Override
        public int[] window() {
            return new int[] {GlsmSdlHeadlessRig.SIZE, GlsmSdlHeadlessRig.SIZE};
        }

        @Override
        public boolean has(Need need) {
            // Known failures: list what SDL GPU lacks there to notice when the feature comes
            return true;
        }

        @Override
        public KnownFailures knownFailures() {
            return SdlKnownFailures.ofDevice();
        }
    };

    private static boolean isSuite(ExtensionContext context) {
        return GlSuite.class.isAssignableFrom(context.getRequiredTestClass());
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        GlSuite.setBackend(BACKEND);
        GlsmSdlHeadlessRig.boot();
        if (isSuite(context)) GlsmSdlHeadlessRig.installFinalTarget(GlsmSdlHeadlessRig.SIZE, GlsmSdlHeadlessRig.SIZE);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        GlsmSdlHeadlessRig.beginFrame();
        GlsmSdlHeadlessRig.resetState();
        if (!isSuite(context)) GlsmSdlHeadlessRig.beginFrameAndClear();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        final List<String> leaks = GlState.closeLeaks();
        GlsmSdlHeadlessRig.endFrame();
        GlsmRedirectAgent.assertNoFailures();
        assertEquals(List.of(), leaks, "left open by the test");
    }

    @Override
    public void afterAll(ExtensionContext context) {
        if (isSuite(context)) GlsmSdlHeadlessRig.dropFinalTarget();
    }
}
