package net.coderbot.iris.celeritas;

import com.google.common.collect.ImmutableSet;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CeleritasTerrainPipelineTest {
    @Test
    void translucentShadowTerrainUsesPackBlend() {
        final BlendModeOverride packBlend = new BlendModeOverride(null);
        final ProgramSource shadow = mock(ProgramSource.class, RETURNS_DEEP_STUBS);
        when(shadow.getDirectives().getBlendModeOverride()).thenReturn(Optional.of(packBlend));

        final CeleritasTerrainPipeline pipeline = new CeleritasTerrainPipeline(null, null, null, null, null,
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(shadow),
            null, null, null, null, null, null,
            null, ImmutableSet.of(), ImmutableSet.of(), null);

        assertSame(packBlend, pipeline.getPassInfo(IrisTerrainPass.SHADOW_TRANSLUCENT).blendModeOverride());
    }
}
