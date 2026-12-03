package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMeshProvider;
import com.gtnewhorizons.angelica.api.tesr.TesrMeshSink;
import com.gtnewhorizons.angelica.api.tesr.culling.TesrCullPredicate;
import net.minecraft.tileentity.TileEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TesrProviderDispatchTest {

    @Test
    void onlyOptedInRenderersCanSkipAnInstance() {
        final TileEntity skipped = new TileEntity();
        final TesrCullPredicate predicate = tile -> tile == skipped;
        assertTrue(TesrProviderDispatch.canSkip(predicate, skipped));
        assertFalse(TesrProviderDispatch.canSkip(predicate, new TileEntity()));
        assertFalse(TesrProviderDispatch.canSkip(new Object(), skipped));
        assertFalse(TesrProviderDispatch.canSkip(null, skipped));
    }

    private static final class FakeProvider implements TesrMeshProvider {
        private final Object key;
        FakeProvider(Object key) { this.key = key; }
        @Override public Object angelica$meshKey(TileEntity te) { return key; }
        @Override public void angelica$build(TesrMeshSink sink, TileEntity te) {}
    }

    @Test
    void nullMeshKeyFallsBackToNormalRender() {
        assertFalse(TesrProviderDispatch.tryRender(new FakeProvider(null), null, 0, 0, 0));
    }
}
