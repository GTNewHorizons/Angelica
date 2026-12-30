package com.gtnewhorizons.angelica.glsm.backend;

import com.google.common.primitives.Ints;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class BackendStartGuard {

    private static final Logger LOGGER = LogManager.getLogger("Angelica/BackendStartGuard");

    static final int STRIKE_LIMIT = 3;

    public static final BackendStartGuard SDL_GPU = new BackendStartGuard("SDL GPU", "sdlgpu");
    public static final BackendStartGuard VULKAN = new BackendStartGuard("Vulkan", "vulkan");

    private final String backend;
    private final String filePrefix;
    private File marker;
    private File verified;
    private String key;
    private String failure;
    private int strikes;
    private boolean pending;
    private boolean tripped;
    private boolean counting;

    private BackendStartGuard(String backend, String filePrefix) {
        this.backend = backend;
        this.filePrefix = filePrefix;
    }

    public boolean beginUntilFirstScreen(File dir, boolean configured, boolean flagForced) {
        failure = "did not reach the first screen";
        return begin(dir, configured, flagForced, null);
    }

    public boolean beginUntilVerified(File dir, boolean configured, boolean flagForced, int requirementsRevision, String requestedDriver) {
        failure = "failed to bring up the device";
        return begin(dir, configured, flagForced, requirementsRevision + "/" + requestedDriver);
    }

    private boolean begin(File dir, boolean configured, boolean flagForced, String key) {
        marker = new File(dir, filePrefix + "-starting");
        verified = new File(dir, filePrefix + "-verified");
        this.key = key;
        pending = tripped = counting = false;
        strikes = 0;
        if (flagForced) return false;
        if (!configured) {
            delete(marker);
            return false;
        }
        counting = true;
        if (key != null && key.equals(read(verified))) return false;
        final String count = read(marker);
        final Integer parsed = count == null ? null : Ints.tryParse(count.trim());
        strikes = parsed == null ? 0 : parsed;
        if (strikes >= STRIKE_LIMIT) {
            LOGGER.warn("{} {} {} times in a row; resetting the render backend to OpenGL", backend, failure, strikes);
            delete(marker);
            tripped = true;
            return true;
        }
        if (strikes == STRIKE_LIMIT - 1) {
            LOGGER.warn("{} {} {} times in a row; one more and the render backend switches to OpenGL", backend, failure, strikes);
        } else if (strikes > 0) {
            if (key == null) LOGGER.info("The last start with {} ended before the first screen", backend);
            else LOGGER.info("The last start ended while bringing up the {} device", backend);
        }
        pending = true;
        return false;
    }

    public void arm() {
        if (pending) write(marker, Integer.toString(strikes + 1));
    }

    public void disarm() {
        if (pending) delete(marker);
    }

    public void strike() {
        if (!counting) return;
        delete(verified);
        write(marker, Integer.toString(strikes + 1));
        pending = false;
    }

    public void latch() {
        if (!pending) return;
        pending = false;
        if (key == null) {
            delete(marker);
            return;
        }
        write(verified, key);
        LOGGER.info("{} booted; the startup guard stays off until the requirements revision or driver changes", backend);
    }

    public boolean tripped() {
        return tripped;
    }

    private static String read(File file) {
        try {
            return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            LOGGER.warn("Could not read {}: {}", file, e.toString());
            return null;
        }
    }

    private static void write(File file, String content) {
        try {
            Files.createDirectories(file.toPath().getParent());
            Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOGGER.warn("Could not write {}: {}", file, e.toString());
        }
    }

    private static void delete(File file) {
        if (file.isFile() && !file.delete()) LOGGER.warn("Could not delete {}", file);
    }
}
