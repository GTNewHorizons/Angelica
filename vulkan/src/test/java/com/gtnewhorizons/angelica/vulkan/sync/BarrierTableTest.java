package com.gtnewhorizons.angelica.vulkan.sync;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.vulkan.sync.ImageUse.COLOR_ATTACHMENT;
import static com.gtnewhorizons.angelica.vulkan.sync.ImageUse.SAMPLED;
import static com.gtnewhorizons.angelica.vulkan.sync.ImageUse.TRANSFER_DST;
import static com.gtnewhorizons.angelica.vulkan.sync.ImageUse.TRANSFER_SRC;
import static com.gtnewhorizons.angelica.vulkan.sync.ImageUse.UNDEFINED;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BarrierTableTest {

    private static final long NONE = ResourceAccessTracker.NO_SCOPE;
    private static final long CS = VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
    private static final long FS = VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
    private static final long VS = VK13.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT;
    private static final long INDIRECT = VK13.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT;
    private static final long VERTICES = VK13.VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT;
    private static final long DRAWS = ResourceAccessTracker.GRAPHICS_STAGES;
    private static final long READ = VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT;
    private static final long WRITE = VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;
    private static final long UNIFORM = VK13.VK_ACCESS_2_UNIFORM_READ_BIT;
    private static final long COMMAND = VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT;
    private static final long VERTEX = VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT;
    private static final int IMAGE_BIT = GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT;

    private static final ImageUse IN_FS = sampled(FS);
    private static final ImageUse IN_VS = sampled(VS);
    private static final ImageUse IN_BOTH = sampled(FS | VS);
    private static final ImageUse STORE_CS = ImageUse.storage(CS, true, true, false);
    private static final ImageUse STORE_FS = ImageUse.storage(FS, true, true, false);
    private static final ImageUse STORE_VS = ImageUse.storage(VS, true, true, false);
    private static final ImageUse LOAD_CS = ImageUse.storage(CS, true, false, false);
    private static final ImageUse LOAD_FS = ImageUse.storage(FS, true, false, false);
    private static final ImageUse LOAD_VS = ImageUse.storage(VS, true, false, false);
    private static final ImageUse ONLY_STORE_FS = ImageUse.storage(FS, false, true, false);
    private static final ImageUse COPIED_IN_PLACE = ImageUse.of(TRANSFER_DST.layout(), TRANSFER_DST.stages(), VK13.VK_ACCESS_2_TRANSFER_READ_BIT);
    private static final ImageUse NO_CONTENT = TRANSFER_DST.undefined().unaccessed();

    private static final SubresourceRange LEVEL_0 = SubresourceRange.of(0, 0, 1);
    private static final SubresourceRange LEVEL_1 = SubresourceRange.of(1, 0, 1);
    private static final SubresourceRange LEVEL_2 = SubresourceRange.of(2, 0, 1);
    private static final SubresourceRange FACE_3 = SubresourceRange.of(0, 3, 1);
    private static final SubresourceRange FACES_0 = SubresourceRange.of(0, 0, 6);

    private final BarrierBatch batch = new BarrierBatch();
    private final BarrierBatch prologue = new BarrierBatch();
    private CommandBufferLayouts commands = new CommandBufferLayouts();
    private final GlobalImageState global = new GlobalImageState();
    private final ResourceAccessTracker tracker = new ResourceAccessTracker(batch);
    private TrackedImage image;
    private Object buffer = "A";

    private interface Step extends Consumer<BarrierTableTest> {}

    private record Barrier(SubresourceRange range, ImageUse from, ImageUse to) {
        String of(TrackedImage image) {
            final SubresourceRange r = range == null ? image.whole() : range;
            final ImageBarrier barrier = new ImageBarrier();
            barrier.set(image, r.baseLevel(), r.levelCount(), r.baseLayer(), r.layerCount(), from, to);
            return barrier.toString();
        }
    }

    private static ImageUse sampled(long stages) {
        return ImageUse.of(SAMPLED.layout(), stages, VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
    }

    private static Barrier barrier(ImageUse from, ImageUse to) {
        return barrier(null, from, to);
    }

    private static Barrier barrier(SubresourceRange range, ImageUse from, ImageUse to) {
        return new Barrier(range, from, to);
    }

    private SubresourceRange range(SubresourceRange range) {
        return range == null ? image.whole() : range;
    }

    private void assertBarriers(BarrierBatch in, int commands, Barrier... expected) {
        final List<String> pending = Arrays.stream(Reflect.<ImageBarrier[]>get(in, "barriers")).limit(Reflect.<Integer>get(in, "size")).map(ImageBarrier::toString).toList();
        assertEquals(Arrays.stream(expected).map(b -> b.of(image)).toList(), pending);
        assertEquals(commands, Reflect.<Integer>get(in, "groupCount"), "commands");
        in.clear();
    }

    private static Step use(ImageUse use) {
        return use(null, use);
    }

    private static Step use(SubresourceRange range, ImageUse use) {
        return t -> t.commands.require(t.image, t.range(range), use, t.batch);
    }

    private static Step discard(SubresourceRange range) {
        return t -> t.commands.discard(t.image, t.range(range), TRANSFER_DST, t.batch);
    }

    private static Step settle() {
        return t -> t.commands.settle(SAMPLED, t.batch);
    }

    private static Step reset() {
        return t -> t.commands.clear();
    }

    private static Step forget() {
        return t -> t.global.forget(t.image);
    }

    private static Step scope(long scope) {
        return scope(null, scope);
    }

    private static Step scope(SubresourceRange range, long scope) {
        return t -> t.commands.entry(t.image).usedInScope(t.range(range), scope);
    }

    private static Step merge(ImageUse use) {
        return t -> t.commands.entry(t.image).merge(t.image.whole(), use);
    }

    private static Step joins(SubresourceRange range, ImageUse use, long scope, boolean expected) {
        return t -> assertEquals(expected, t.commands.entry(t.image).mergeable(t.range(range), use, scope), use + " in scope " + scope);
    }

    private static Step firstUse(ImageUse use) {
        return t -> assertSame(use, t.commands.get(0).firstUse(0));
    }

    private static Step fails(Step step) {
        return t -> assertThrows(RuntimeException.class, () -> step.accept(t));
    }

    private static Step pending(int commands, Barrier... expected) {
        return t -> t.assertBarriers(t.batch, commands, expected);
    }

    private static Step pending(Barrier... expected) {
        return pending(expected.length == 0 ? 0 : 1, expected);
    }

    private static Step submit(Barrier... expected) {
        return t -> {
            t.global.reconcile(t.commands, t.prologue);
            t.assertBarriers(t.prologue, expected.length == 0 ? 0 : 1, expected);
            t.commands = new CommandBufferLayouts();
        };
    }

    private static Step presented(Barrier... expected) {
        return t -> {
            t.global.use(t.image, TRANSFER_SRC, t.prologue);
            t.assertBarriers(t.prologue, expected.length == 0 ? 0 : 1, expected);
        };
    }

    private static Arguments row(String name, int levels, int layers, Step... steps) {
        return Arguments.of(name, new TrackedImage(1L, VK10.VK_IMAGE_ASPECT_COLOR_BIT, name, levels, layers), steps);
    }

    private static Arguments flat(String name, Step... steps) {
        return row(name, 1, 1, steps);
    }

    private static Arguments levels(String name, Step... steps) {
        return row(name, 3, 1, steps);
    }

    private static Arguments cube(String name, Step... steps) {
        return row(name, 4, 6, steps);
    }

    private static Arguments buffer(String name, Step... steps) {
        return row(name, 1, 1, steps);
    }

    static Stream<Arguments> images() {
        return Stream.of(
            flat("another layout", use(COLOR_ATTACHMENT), pending(), use(TRANSFER_SRC), pending(barrier(COLOR_ATTACHMENT, TRANSFER_SRC)), firstUse(COLOR_ATTACHMENT)),
            flat("a write waits for all reads", use(IN_FS), use(IN_VS), pending(), firstUse(IN_BOTH), use(COLOR_ATTACHMENT), pending(barrier(IN_BOTH, COLOR_ATTACHMENT))),
            flat("a read after a write in one layout", use(TRANSFER_DST), use(COPIED_IN_PLACE), pending(barrier(TRANSFER_DST, TRANSFER_DST.plus(COPIED_IN_PLACE)))),
            flat("a stage that the last barrier missed", use(COLOR_ATTACHMENT), use(IN_FS), pending(barrier(COLOR_ATTACHMENT, IN_FS)), use(IN_VS), pending(barrier(IN_FS, IN_BOTH))),
            flat("a read after a transition for no access", use(COLOR_ATTACHMENT), use(SAMPLED.unaccessed()), pending(barrier(COLOR_ATTACHMENT, SAMPLED.unaccessed())), use(SAMPLED), pending(barrier(SAMPLED.unaccessed(), SAMPLED))),
            flat("transitions with nothing between them are one", use(TRANSFER_DST), use(TRANSFER_SRC), use(COLOR_ATTACHMENT), pending(barrier(TRANSFER_DST, COLOR_ATTACHMENT))),
            flat("draws of one scope are unordered", use(STORE_CS), use(STORE_FS), scope(7L), joins(null, STORE_FS, 7L, true), joins(null, LOAD_VS, 7L, false), joins(null, IN_FS, 7L, false),
                joins(null, STORE_FS, NONE, false), merge(STORE_FS), fails(merge(LOAD_VS))),
            flat("loads and stores in turn", use(STORE_CS), use(LOAD_FS), use(ONLY_STORE_FS), scope(7L), merge(LOAD_FS), joins(null, ONLY_STORE_FS, 7L, true), joins(null, LOAD_FS, 7L, true)),
            flat("a store waits for loads from before its scope", use(LOAD_CS), use(LOAD_FS), scope(7L), joins(null, STORE_FS, 7L, false)),
            flat("a store waits for loads of an earlier scope", use(LOAD_FS), scope(6L), use(LOAD_FS), scope(7L), joins(null, STORE_FS, 7L, false)),
            flat("first uses in a scope widen what the submit waits for", use(STORE_FS), scope(7L), joins(null, STORE_VS, 7L, true), merge(STORE_VS), firstUse(STORE_FS.plus(STORE_VS))),
            levels("a level used in another scope", use(STORE_FS), scope(LEVEL_1, 6L), scope(LEVEL_0, 7L), joins(LEVEL_0, STORE_FS, 7L, true), joins(LEVEL_1, STORE_FS, 7L, false), joins(null, STORE_FS, 7L, false)),

            cube("a whole image is one barrier", use(TRANSFER_DST), use(SAMPLED), pending(barrier(TRANSFER_DST, SAMPLED))),
            levels("a chain of levels", use(LEVEL_0, TRANSFER_SRC), use(LEVEL_1, TRANSFER_DST), pending(), use(LEVEL_1, TRANSFER_SRC), use(LEVEL_2, TRANSFER_DST),
                pending(barrier(LEVEL_1, TRANSFER_DST, TRANSFER_SRC)), use(SAMPLED),
                pending(barrier(new SubresourceRange(0, 2, 0, 1), TRANSFER_SRC, SAMPLED), barrier(LEVEL_2, TRANSFER_DST, SAMPLED))),
            cube("runs of layers of different widths", use(TRANSFER_DST), use(SubresourceRange.of(1, 2, 2), TRANSFER_SRC), pending(barrier(SubresourceRange.of(1, 2, 2), TRANSFER_DST, TRANSFER_SRC)),
                use(new SubresourceRange(0, 2, 0, 6), SAMPLED), pending(barrier(FACES_0, TRANSFER_DST, SAMPLED), barrier(SubresourceRange.of(1, 0, 2), TRANSFER_DST, SAMPLED),
                    barrier(SubresourceRange.of(1, 2, 2), TRANSFER_SRC, SAMPLED), barrier(SubresourceRange.of(1, 4, 2), TRANSFER_DST, SAMPLED))),
            cube("a part after the whole, and the same part again", use(COLOR_ATTACHMENT), use(TRANSFER_DST), use(FACES_0, TRANSFER_SRC), use(FACES_0, SAMPLED),
                pending(2, barrier(COLOR_ATTACHMENT, TRANSFER_DST), barrier(FACES_0, TRANSFER_DST, SAMPLED))),
            cube("ranges past the image", fails(use(SubresourceRange.of(0, 5, 2), SAMPLED)), fails(use(SubresourceRange.of(4, 0, 1), SAMPLED))),
            cube("a new recording knows nothing", use(TRANSFER_DST), reset(), use(SAMPLED), pending(), submit(barrier(UNDEFINED, SAMPLED))),

            levels("the end brings back only what was used", use(LEVEL_0, TRANSFER_DST), use(LEVEL_0, TRANSFER_DST), pending(barrier(LEVEL_0, TRANSFER_DST, TRANSFER_DST)),
                settle(), pending(barrier(LEVEL_0, TRANSFER_DST, SAMPLED)), settle(), pending()),
            flat("a discard waits for the use before it", use(SAMPLED), discard(null), pending(barrier(SAMPLED.undefined(), TRANSFER_DST)), firstUse(SAMPLED)),
            levels("a discard of an unused level", discard(LEVEL_0), pending(barrier(LEVEL_0, NO_CONTENT, TRANSFER_DST))),

            flat("each submit goes on from the last use", use(TRANSFER_DST), use(COLOR_ATTACHMENT), submit(barrier(UNDEFINED, TRANSFER_DST)), use(COLOR_ATTACHMENT),
                submit(barrier(COLOR_ATTACHMENT, COLOR_ATTACHMENT)), use(SAMPLED), submit(barrier(COLOR_ATTACHMENT, SAMPLED)), use(SAMPLED), submit(), forget(), use(SAMPLED), submit(barrier(UNDEFINED, SAMPLED))),
            flat("readers of two submits", use(TRANSFER_DST), use(IN_FS), submit(barrier(UNDEFINED, TRANSFER_DST)), use(IN_VS), submit(barrier(IN_FS, IN_BOTH)), use(IN_FS), submit(), use(TRANSFER_DST), submit(barrier(IN_BOTH, TRANSFER_DST))),
            flat("a barrier inside a recording waits for the readers before it too", use(TRANSFER_DST), use(IN_BOTH), submit(barrier(UNDEFINED, TRANSFER_DST)), use(IN_FS), use(TRANSFER_DST), submit(barrier(IN_BOTH, IN_BOTH))),
            flat("a presented image that another recorder drew into before the blit", use(TRANSFER_SRC), submit(barrier(UNDEFINED, TRANSFER_SRC)), presented(), use(COLOR_ATTACHMENT),
                submit(barrier(TRANSFER_SRC, COLOR_ATTACHMENT)), presented(barrier(COLOR_ATTACHMENT, TRANSFER_SRC)), use(SAMPLED), submit(barrier(TRANSFER_SRC, SAMPLED))),
            cube("one face", use(FACE_3, TRANSFER_DST), submit(barrier(FACE_3, UNDEFINED, TRANSFER_DST)), use(SubresourceRange.of(0, 3, 2), TRANSFER_SRC),
                submit(barrier(FACE_3, TRANSFER_DST, TRANSFER_SRC), barrier(SubresourceRange.of(0, 4, 1), UNDEFINED, TRANSFER_SRC))),
            flat("a discard in a later submit", discard(null), submit(), use(SAMPLED), submit(barrier(TRANSFER_DST, SAMPLED)), discard(null),
                submit(barrier(SAMPLED, TRANSFER_DST.unaccessed().withLayout(SAMPLED.layout()))), use(SAMPLED), submit(barrier(TRANSFER_DST, SAMPLED))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"images", "buffers"})
    void theseBarriersAreRecorded(String name, TrackedImage of, Step[] steps) {
        image = of;
        for (Step step : steps) {
            step.accept(this);
        }
    }

    private static Step on(Object buffer) {
        return t -> t.buffer = buffer;
    }

    private static Step wrote(long stages, long scope) {
        return t -> t.tracker.recorded(t.buffer, stages, true, true, scope);
    }

    private static Step read(long stages, long scope) {
        return t -> t.tracker.recorded(t.buffer, stages, false, true, scope);
    }

    private static Step ordered(boolean expected, long stages, long access, long scope) {
        return t -> assertEquals(expected, !t.tracker.wouldBarrier(t.buffer, stages, access, (access & WRITE) != 0L, scope), t.buffer + " in scope " + scope);
    }

    private static Step waits(boolean expected, Step step) {
        return t -> {
            final long[] before = memoryOf(t.batch);
            step.accept(t);
            assertEquals(expected, !Arrays.equals(before, memoryOf(t.batch)));
        };
    }

    private static Step access(boolean waits, long stages, long access, long scope) {
        return waits(waits, t -> t.tracker.access(t.buffer, stages, access, (access & WRITE) != 0L, scope));
    }

    private static Step glBarrier(int bit, long scope) {
        return t -> t.tracker.explicitBarrier(bit, scope);
    }

    private static Step scopeBegins(boolean waits) {
        return waits(waits, t -> t.tracker.beforeScopeBegin());
    }

    private static Step scopeEnds(long scope) {
        return t -> t.tracker.scopeEnded(scope);
    }

    private static Step end(boolean waits) {
        return waits(waits, t -> t.tracker.endCommandBuffer());
    }

    private static Step pendingWrites(boolean expected) {
        return t -> assertEquals(expected, t.tracker.hasPendingWrites());
    }

    private static Step image(boolean write, long scope) {
        return t -> t.tracker.imageUsed(t.image, write, scope);
    }

    private static Step imageOrdered(boolean expected, ImageUse use, long scope) {
        return t -> assertEquals(expected, t.tracker.explicitlyOrdered(t.image, use, scope), use + " in scope " + scope);
    }

    private static long[] memoryOf(BarrierBatch b) {
        return new long[] {b.memorySrcStages(), Reflect.<Long>get(b, "memorySrcAccess"), Reflect.<Long>get(b, "memoryDstStages"), Reflect.<Long>get(b, "memoryDstAccess")};
    }

    private static Step memory(long... expected) {
        return t -> {
            assertArrayEquals(expected.length == 0 ? new long[4] : expected, memoryOf(t.batch));
            t.batch.clear();
        };
    }

    static Stream<Arguments> buffers() {
        return Stream.of(
            buffer("a dispatch reads what the last one wrote", wrote(CS, NONE), access(true, CS, READ, NONE), memory(CS, WRITE, CS, READ), access(false, CS, READ, NONE), memory()),
            buffer("a write after a read only waits", read(INDIRECT, 3L), access(true, CS, READ | WRITE, NONE), memory(INDIRECT, 0L, CS, 0L)),
            buffer("draws of one scope are unordered", wrote(FS, 7L), access(false, FS, READ | WRITE, 7L), ordered(false, FS, READ, 8L)),
            buffer("a write in a scope hides no write before it", wrote(CS, NONE), access(true, FS, READ | WRITE, NONE), wrote(FS, 7L), ordered(true, FS, READ, 7L), ordered(false, VS, READ, 7L)),
            buffer("a write in a scope hides no read before it", read(CS, NONE), access(true, FS, READ | WRITE, NONE), wrote(FS, 7L), ordered(true, FS, READ | WRITE, 7L), ordered(false, VS, READ | WRITE, 7L)),
            buffer("a scope waits only with the stages of draws", read(CS, NONE), on("B"), wrote(CS, NONE), scopeBegins(true), memory(CS, WRITE, DRAWS, ResourceAccessTracker.GRAPHICS_ACCESS), on("A"),
                access(true, CS, READ | WRITE, NONE), memory(CS, 0L, CS, 0L)),
            buffer("each stage that writes waits for the reads", read(CS, NONE), access(true, VS, READ | WRITE, NONE), access(false, VS, READ | WRITE, NONE), access(true, FS, READ | WRITE, NONE), memory(CS, 0L, VS | FS, 0L)),
            buffer("a barrier names all that the write counts as visible to", wrote(CS, NONE), access(true, VS, UNIFORM, NONE), memory(CS, WRITE, VS, UNIFORM), ordered(false, VS, READ, NONE),
                access(true, FS, READ, NONE), memory(CS, WRITE, VS | FS, UNIFORM | READ)),
            buffer("a read before a scope holds back only its first write", read(FS, 6L), read(FS, 7L), ordered(false, FS, WRITE, 7L), access(true, FS, WRITE, NONE), wrote(FS, 8L), read(FS, 8L),
                ordered(true, FS, WRITE, 8L), ordered(false, VS, WRITE, 8L)),

            buffer("glMemoryBarrier lasts until its scope ends", wrote(FS, 7L), ordered(true, FS, READ, 7L), glBarrier(IMAGE_BIT, 7L), memory(), ordered(false, FS, READ, 7L), ordered(false, FS, WRITE, 7L),
                scopeEnds(7L), ordered(true, FS, READ, 7L), scopeBegins(true), memory(FS, WRITE, DRAWS, ResourceAccessTracker.GRAPHICS_ACCESS), ordered(true, FS, READ, 9L)),
            buffer("glMemoryBarrier between loads and a store", read(FS, 7L), glBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT, 7L), ordered(true, FS, READ, 7L), ordered(false, FS, WRITE, 7L)),
            buffer("glMemoryBarrier orders only what it names", wrote(FS, 7L), glBarrier(GL42.GL_COMMAND_BARRIER_BIT, 7L), ordered(true, FS, READ | WRITE, 7L), ordered(false, INDIRECT, COMMAND, 7L)),
            buffer("glMemoryBarrier and images", image(false, 5L), imageOrdered(false, ONLY_STORE_FS, 5L), glBarrier(IMAGE_BIT, 5L), imageOrdered(false, LOAD_FS, 5L), imageOrdered(true, ONLY_STORE_FS, 5L),
                image(true, 5L), pendingWrites(true), imageOrdered(true, LOAD_FS, 5L), imageOrdered(false, LOAD_FS, 6L), scopeEnds(5L), imageOrdered(false, LOAD_FS, 5L), pendingWrites(false)),

            buffer("a scope waits once for the writes before it", wrote(CS, NONE), scopeBegins(true), memory(CS, WRITE, DRAWS, ResourceAccessTracker.GRAPHICS_ACCESS), ordered(true, VERTICES, VERTEX, 4L), scopeBegins(false)),
            buffer("a scope waits for all stages that wrote", wrote(VS, 7L), wrote(FS, 7L), scopeBegins(true), memory(VS | FS, WRITE, DRAWS, ResourceAccessTracker.GRAPHICS_ACCESS)),
            buffer("a scope waits for a write that only dispatches see", wrote(CS, NONE), access(true, CS, READ, NONE), memory(CS, WRITE, CS, READ), scopeBegins(true),
                memory(CS, WRITE, CS | DRAWS, ResourceAccessTracker.GRAPHICS_ACCESS), ordered(true, FS, READ, 4L), access(false, CS, UNIFORM, NONE), scopeBegins(false)),
            buffer("a barrier covers the other writes of its stages", wrote(CS, NONE), on("B"), wrote(CS, NONE), on("drawn"), wrote(FS, 7L), on("A"), access(true, CS, READ | WRITE, NONE),
                on("B"), ordered(true, CS, READ | WRITE, NONE), ordered(false, FS, READ, NONE), on("drawn"), ordered(false, CS, READ, NONE), on("B"), wrote(CS, NONE), ordered(false, CS, READ | WRITE, NONE)),
            buffer("but no write that is visible to more", wrote(CS, NONE), on("B"), wrote(CS, NONE), access(true, VS, UNIFORM, NONE), on("A"), wrote(CS, NONE), access(true, CS, READ, NONE), on("B"), ordered(false, CS, UNIFORM, NONE)),
            buffer("waiting for reads makes no write visible", read(CS, NONE), on("B"), wrote(CS, NONE), on("A"), access(true, CS, WRITE, NONE), on("B"), ordered(false, CS, READ, NONE)),

            buffer("the end makes all visible to everything", wrote(CS, NONE), end(true), pendingWrites(false), memory(CS, WRITE, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK13.VK_PIPELINE_STAGE_2_HOST_BIT,
                VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT | VK13.VK_ACCESS_2_HOST_READ_BIT), end(false)),
            buffer("a new command buffer knows nothing", read(FS, 6L), read(FS, 7L), wrote(FS, 7L), end(true), on("B"), ordered(true, CS, READ | WRITE, NONE), read(FS, 9L), ordered(true, FS, READ | WRITE, 9L),
                on("A"), ordered(true, CS, READ | WRITE, NONE), read(FS, 9L), ordered(true, FS, READ | WRITE, 9L)),
            buffer("the first shader write waits for reads nobody recorded", t -> t.tracker.recorded(t.buffer, VERTICES, false, false, 7L), t -> t.tracker.adopt(t.buffer), ordered(false, FS, WRITE, 7L),
                access(true, CS, READ | WRITE, NONE), memory(DRAWS | CS, 0L, CS, 0L)));
    }
}
