package com.gtnewhorizons.angelica.vulkan.query;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class TimestampConvertTest {

    @ParameterizedTest
    @CsvSource({"64, 1.0, 9007199254740991, 9007199254740991", "64, 52.083332, 100, 5208", "36, 1.0, 1099511627818, 42"})
    void ticksBecomeNanoseconds(int validBits, float period, long ticks, long nanos) {
        assertEquals(nanos, TimestampConvert.of(validBits, period).nanos(ticks));
    }

    @Test
    void aDifferenceCrossesOneWrap() {
        assertEquals(16L, TimestampConvert.of(36, 1.0f).nanos(5L - ((1L << 36) - 11L)));
    }

    @Test
    void noValidBitsMeansNoTimestamps() {
        assertFalse(TimestampConvert.of(0, 0.0f).supported());
    }
}
