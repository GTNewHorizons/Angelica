package com.gtnewhorizons.angelica.vulkan.shader;

final class LinkRejectedException extends RuntimeException {

    LinkRejectedException(String infoLog) {
        super(infoLog, null, false, false);
    }
}
