package com.gtnewhorizons.angelica.api.terrain;

import com.gtnewhorizons.angelica.client.rendering.AngelicaFogService;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@GLCoreTest
class TerrainViewTest {
    @Test
    void restoreViewAndSearch() {
        final var view = new TerrainView(true, true);
        final var search = new TerrainSearch(-4, 0, 5, 12);
        final var oldView = TerrainView.set(view);
        final var oldSearch = TerrainSearch.set(search);
        try {
            assertEquals(Float.MAX_VALUE, AngelicaFogService.INSTANCE.getFogEnd());
            assertEquals(0f, AngelicaFogService.INSTANCE.getFogDensity());
            assertThrows(NullPointerException.class, () -> TerrainView.set(null));
            assertThrows(IllegalArgumentException.class, () -> new TerrainSearch(0, 0, 0, -1));
            assertSame(view, TerrainView.current());
            assertSame(search, TerrainSearch.set(search));
        } finally {
            TerrainView.set(oldView);
            TerrainSearch.set(oldSearch);
        }
        assertSame(oldView, TerrainView.current());
        assertSame(oldSearch, TerrainSearch.current());
    }
}
