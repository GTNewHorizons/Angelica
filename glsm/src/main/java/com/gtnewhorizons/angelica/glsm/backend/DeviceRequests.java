package com.gtnewhorizons.angelica.glsm.backend;

import org.apache.logging.log4j.LogManager;

import java.util.ArrayList;
import java.util.List;

public final class DeviceRequests {

    private static final List<DeviceRequest> REQUESTS = new ArrayList<>();
    private static boolean closed;

    private DeviceRequests() {}

    public static synchronized void submit(DeviceRequest request) {
        final String mistake = closed ? "it came after the window was created, a coremod has to make it" : request.mistake();
        if (mistake != null) {
            request.problem = mistake;
            LogManager.getLogger("Angelica/Vulkan").error("The Vulkan request of {} is refused: {}", request.mod, mistake);
            return;
        }
        REQUESTS.add(request);
    }

    public static synchronized List<DeviceRequest> close() {
        closed = true;
        return List.copyOf(REQUESTS);
    }

    public static synchronized void refuseAll(String problem) {
        for (DeviceRequest request : REQUESTS) {
            request.problem = problem;
        }
    }
}
