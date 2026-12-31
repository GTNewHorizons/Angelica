package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class Failures {

    private static final List<String> SEEN = new ArrayList<>();
    private static volatile String lastFailedLink = "";

    private Failures() {}

    static void install() {
        final AbstractAppender appender = new AbstractAppender("vulkanGlRig", null, null) {
            @Override
            public void append(LogEvent event) {
                if (event.getLevel() != Level.ERROR && event.getLevel() != Level.FATAL) return;
                final String message = event.getMessage().getFormattedMessage();
                if (message.contains(" failed to link: ")) {
                    lastFailedLink = message;
                    return;
                }
                final Throwable thrown = event.getThrown();
                add("logged: " + message + (thrown != null ? " " + thrown : ""));
            }
        };
        appender.start();
        ((Logger) LogManager.getLogger("Angelica/Vulkan")).addAppender(appender);
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> add("uncaught on " + thread.getName() + ": " + e));
    }

    static synchronized void add(String what) {
        SEEN.add(what);
    }

    static String lastFailedLink() {
        return lastFailedLink;
    }

    static void takeMessages(Pattern allowed) {
        final List<String> messages = new ArrayList<>(VkRig.drainErrors());
        messages.addAll(drain());
        for (String message : messages) {
            assertTrue(allowed.matcher(message).find(), message);
        }
    }

    static synchronized List<String> drain() {
        final List<String> out = List.copyOf(SEEN);
        SEEN.clear();
        return out;
    }
}
