package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.memory.BufferUpdatePolicy.Inputs;
import com.gtnewhorizons.angelica.vulkan.memory.BufferUpdatePolicy.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class BufferUpdatePolicyTest {

    private static final long SIZE = 1024;
    private static final long LARGE = 1L << 30;

    private static final Consumer<Inputs> IDLE = _ -> {};
    private static final Consumer<Inputs> MAPPED = in -> in.mapped = true;
    private static final Consumer<Inputs> BUSY = in -> in.busy = true;
    private static final Consumer<Inputs> HOISTED = in -> in.used = true;
    private static final Consumer<Inputs> READ = in -> in.used = in.referenced = true;
    private static final Consumer<Inputs> IMMUTABLE = in -> in.mutable = false;
    private static final Consumer<Inputs> BUFFER = in -> in.cpuSource = false;
    private static final Consumer<Inputs> BIG = in -> in.size = LARGE;
    private static final Consumer<Inputs> UNDEFINED = in -> {
        in.undefined = in.used = in.referenced = in.busy = true;
        in.size = LARGE;
    };

    private static Arguments row(String name, Consumer<Inputs> given, long bytes, Path path) {
        return arguments(name, given, bytes, path);
    }

    static Stream<Arguments> updates() {
        return Stream.of(
            row("mapped memory", MAPPED, 64, Path.MAPPED_WRITE),
            row("mapped immutable memory", MAPPED.andThen(IMMUTABLE), 64, Path.MAPPED_WRITE),
            row("mapped memory from a buffer", MAPPED.andThen(BUFFER), 64, Path.HOISTED_COPY),
            row("mapped memory with a copy underway", MAPPED.andThen(HOISTED), 64, Path.HOISTED_COPY),
            row("mapped memory in use", MAPPED.andThen(BUSY), 64, Path.HOISTED_COPY_AFTER_SUBMITS),
            row("an undefined range of mapped memory in use", MAPPED.andThen(UNDEFINED), 64, Path.MAPPED_WRITE),
            row("the same from a buffer", MAPPED.andThen(UNDEFINED).andThen(BUFFER), 64, Path.INLINE_COPY),
            row("an undefined range that is not mapped", UNDEFINED, 64, Path.INLINE_COPY),
            row("idle", IDLE, 64, Path.HOISTED_COPY),

            row("busy, a part", BUSY, SIZE - 4, Path.HOISTED_COPY_AFTER_SUBMITS),
            row("busy, all of it", BUSY.andThen(BIG), LARGE, Path.RENAME),
            row("mapped and busy, all of it", MAPPED.andThen(BUSY), SIZE, Path.RENAME),
            row("busy, immutable", BUSY.andThen(IMMUTABLE), SIZE, Path.HOISTED_COPY_AFTER_SUBMITS),

            row("read here, a part", READ, 64, Path.INLINE_COPY),
            row("read here, all of it", READ.andThen(BIG), LARGE, Path.RENAME),
            row("read here, immutable", READ.andThen(BUSY).andThen(IMMUTABLE), SIZE, Path.INLINE_COPY),
            row("inline from a buffer", READ.andThen(BUFFER), 64, Path.INLINE_COPY),

            row("a source written here", BUFFER.andThen(in -> in.sourceWritten = true), 64, Path.INLINE_COPY),
            row("a source written here into mapped memory", MAPPED.andThen(BUFFER).andThen(in -> in.sourceWritten = true), 64, Path.INLINE_COPY),
            row("used in the prologue", HOISTED, 64, Path.HOISTED_COPY),
            row("used in the prologue and before", HOISTED.andThen(BUSY), 64, Path.HOISTED_COPY_AFTER_SUBMITS),
            row("used in the prologue and here", HOISTED.andThen(READ), 64, Path.INLINE_COPY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("updates")
    void anUpdateTakesThePathThatKeepsGlOrder(String name, Consumer<Inputs> given, long bytes, Path path) {
        final Inputs in = new Inputs();
        in.mutable = in.cpuSource = true;
        in.size = SIZE;
        given.accept(in);
        assertEquals(path, BufferUpdatePolicy.choose(in, bytes));
    }
}
