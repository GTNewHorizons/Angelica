package com.gtnewhorizons.angelica.vulkan.window;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public final class LogLines {

    private LogLines() {}

    public static List<String> of(Level from, Executable calls) {
        final List<String> lines = Collections.synchronizedList(new ArrayList<>());
        final AbstractAppender appender = new AbstractAppender("logLines", null, null) {
            @Override
            public void append(LogEvent event) {
                if (!event.getLevel().isAtLeastAsSpecificAs(from)) return;
                final Throwable thrown = event.getThrown();
                lines.add(event.getLevel() + " " + event.getMessage().getFormattedMessage() + (thrown == null ? "" : " / " + thrown.getMessage()));
            }
        };
        final Logger logger = (Logger) LogManager.getLogger("Angelica/Vulkan");
        final Level level = logger.getLevel();
        appender.start();
        // The first addAppender resets the level
        logger.addAppender(appender);
        logger.setLevel(from);
        try {
            assertDoesNotThrow(calls);
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(level);
        }
        return List.copyOf(lines);
    }
}
