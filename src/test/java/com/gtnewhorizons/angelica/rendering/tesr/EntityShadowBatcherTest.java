package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource.GroupIdKind;
import net.coderbot.batchedentityrendering.impl.BufferSegment;
import net.coderbot.batchedentityrendering.impl.BufferSourceProbe;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4f;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EntityShadowBatcherTest {

    @ParameterizedTest
    @EnumSource(GroupIdKind.class)
    void shadowQuadsCarryTheNamedEntityId(GroupIdKind kind) {
        final var settings = BlockRenderingSettings.INSTANCE;
        final var originalIds = settings.getEntityIds();
        final var state = CapturedRenderingState.INSTANCE;
        state.pushCurrentEntityAndItem();
        try {
            settings.setEntityIds(id -> "entity_shadow".equals(((NamespacedId) id).getName()) ? 4242 : -1);
            state.setCurrentEntityAndItem(7, 0);
            final AngelicaBufferSource source = new AngelicaBufferSource();
            source.setIdKind(kind);
            final EntityShadowBatcher batcher = new EntityShadowBatcher();
            Reflect.set(batcher, "count", 1);
            final Matrix4f[] mvs = Reflect.get(batcher, "mvs");
            mvs[0] = new Matrix4f();
            final int[] recordMv = Reflect.get(batcher, "recordMv");
            recordMv[0] = 0;

            batcher.flush(source, true);

            final RenderLayer layer = Reflect.invoke(batcher, "layer", new Class<?>[0]);
            BufferSourceProbe.prepare(source);
            final List<BufferSegment> segments = BufferSourceProbe.segmentsFor(source, layer);
            assertEquals(1, segments.size());
            assertEquals(4242, segments.get(0).getEntityId());
            assertEquals(7, state.getCurrentRenderedEntity());
        } finally {
            settings.setEntityIds(originalIds);
            state.popCurrentEntityAndItem();
        }
    }
}
