package com.gtnewhorizons.angelica.spirv.util;

import org.lwjgl.util.spvc.Spv;

import java.nio.IntBuffer;

public final class SpirvWords {

    public static final int HEADER_WORDS = 5;
    public static final int BOUND_WORD = 3;

    private SpirvWords() {}

    public static int opcode(int word0) {
        return word0 & Spv.SpvOpCodeMask;
    }

    public static int length(int word0) {
        return word0 >>> Spv.SpvWordCountShift;
    }

    /** A zero word count reads as OpNop so a walk over {@link #next} ends there without decoding it. */
    public static int opcode(IntBuffer words, int i) {
        final int word0 = words.get(i);
        return length(word0) == 0 ? Spv.SpvOpNop : opcode(word0);
    }

    public static int next(IntBuffer words, int i) {
        final int len = length(words.get(i));
        return len == 0 ? words.limit() : i + len;
    }
}
