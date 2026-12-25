package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

final class GlsmSdlTransferThread implements BeforeAllCallback, AfterAllCallback {

    private TransferThread installed;

    @Override public void beforeAll(ExtensionContext context) {
        installed = GlsmSdlHeadlessRig.installTransferThread();
    }

    @Override public void afterAll(ExtensionContext context) throws InterruptedException {
        GlsmSdlHeadlessRig.removeTransferThread(installed);
    }
}
