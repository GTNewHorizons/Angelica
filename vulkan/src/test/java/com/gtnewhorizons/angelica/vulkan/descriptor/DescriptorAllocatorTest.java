package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetLayout;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.vulkan.descriptor.FakeDescriptors.samplers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class DescriptorAllocatorTest {

    private final FakeDriver driver = new FakeDriver();
    private final List<Destroyable> retired = new ArrayList<>();
    private final RecordingEpochs epochs = new RecordingEpochs();
    private final DescriptorAllocator allocator = new DescriptorAllocator(driver.device(), retired::add, 0);
    private final SetLayout layout = new SetLayout(samplers(1), 7L, 1L);
    private final long[] words = {1L, 2L, 3L};

    private void submit(long value) {
        epochs.begin();
        epochs.submitted(value);
        allocator.rolled(epochs);
    }

    private int pools() {
        return driver.live("DescriptorPool").size();
    }

    @Test
    void setsAreFoundInEveryOrder() {
        final long[] sets = new long[3];
        for (int i = 0; i < sets.length; i++) {
            sets[i] = allocator.allocate(layout, new long[] {i}, 1);
        }
        for (int i : new int[] {0, 1, 2, 0, 1, 2, 2, 0, 2, 1, 0, 0, 1}) {
            assertEquals(sets[i], allocator.find(layout, new long[] {i}, 1));
        }
    }

    @Test
    void aSetIsFoundAgainOnlyByItsLayoutAndEveryWord() {
        final long set = allocator.allocate(layout, words, 3);
        assertEquals(set, allocator.find(layout, new long[] {1L, 2L, 3L, 99L}, 3));
        assertEquals(0L, allocator.find(layout, words, 2));
        assertEquals(0L, allocator.find(layout, new long[] {1L, 2L, 4L}, 3));
        assertEquals(0L, allocator.find(new SetLayout(samplers(1), 7L, 2L), words, 3), "a reused handle is another layout");
        final long[] sets = new long[DescriptorAllocator.SETS_PER_POOL];
        for (int i = 0; i < sets.length; i++) {
            sets[i] = allocator.allocate(layout, new long[] {i, i, i}, 3);
        }
        for (int i = 0; i < sets.length; i++) {
            assertEquals(sets[i], allocator.find(layout, new long[] {i, i, i}, 3));
        }
        assertEquals(2, pools(), "one more than a pool holds");
    }

    @Test
    void poolsAreNotDestroyedBeforeTheGpuIsDoneWithThem() {
        allocator.allocate(layout, words, 3);
        submit(5);
        assertEquals(0L, allocator.find(layout, words, 3), "a new generation starts empty");
        allocator.allocate(layout, words, 3);
        assertEquals(2, pools());
        retired.forEach(Destroyable::destroy);
        assertEquals(1, pools());
        allocator.destroy();
        assertEquals(0, pools());
    }

    @Test
    void theGenerationChangesWhenSetsAreInvalidated() {
        final long before = allocator.generation();
        submit(1);
        assertEquals(before, allocator.generation(), "nothing was handed out");
        allocator.allocate(layout, words, 3);
        submit(2);
        assertNotEquals(before, allocator.generation());
    }

    @Test
    void aGenerationLastsUntilItHasMoreSetsThanAreKept() {
        final DescriptorAllocator keeping = new DescriptorAllocator(driver.device(), retired::add, 1);
        final long set = keeping.allocate(layout, words, 3);
        keeping.rolled(epochs);
        assertEquals(set, keeping.find(layout, words, 3));
        keeping.allocate(layout, words, 2);
        keeping.rolled(epochs);
        assertEquals(0L, keeping.find(layout, words, 3));
    }
}
