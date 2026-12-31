package com.gtnewhorizons.angelica.vulkan.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepeatLimitTest {

    private final RepeatLimit limit = new RepeatLimit();

    private int allowed() {
        int allowed = 0;
        for (int i = 0; i < 10_000; i++) {
            if (limit.count(false, 0, "text " + i) != 0) allowed++;
        }
        return allowed;
    }

    @Test
    void anErrorIsNotLostAmongOtherMessages() {
        allowed();
        assertEquals(1, limit.count(true, 0, "an error"));
    }

    @Test
    void messagesThatAreAllDifferentEndToo() {
        assertEquals(256 + RepeatLimit.REPEATS, allowed());
    }
}
