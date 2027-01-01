package com.gtnewhorizons.angelica.compat.endlessids;

import net.minecraft.world.chunk.NibbleArray;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EndlessIDsCompatTest {
    @ParameterizedTest(name = "IDs up to {0}")
    @ValueSource(ints = {0xFF, 0xFFF, 0xFFFF, 0xFFFFFF})
    void readsBackEveryBlock(int maxId) {
        final int[] ids = new Random(1).ints(4096, 0, maxId + 1).toArray();
        final byte[] b1 = new byte[4096];
        final NibbleArray b2Low = new NibbleArray(4096, 4), b2High = new NibbleArray(4096, 4);
        final byte[] b3 = new byte[4096];
        for (int i = 0; i < 4096; i++) {
            final int x = i & 15, y = i >> 8, z = i >> 4 & 15;
            b1[i] = (byte) ids[i];
            b2Low.set(x, y, z, ids[i] >> 8);
            b2High.set(x, y, z, ids[i] >> 12);
            b3[i] = (byte) (ids[i] >> 16);
        }
        final byte[] low = maxId > 0xFF ? b2Low.data : null, high = maxId > 0xFFF ? b2High.data : null, top = maxId > 0xFFFF ? b3 : null;
        for (int i = 0; i < 4096; i++) assertEquals(ids[i], EndlessIDsCompat.blockId(b1, low, high, top, i), "block " + i);
    }
}
