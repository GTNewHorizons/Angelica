package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InstanceIdTest {

    @ParameterizedTest
    @CsvSource({"false,gl_InstanceIndex", "true,(gl_InstanceIndex - gl_BaseInstance)"})
    void onlyTheTargetThatAsksCountsFromZero(boolean fromZero, String expected) {
        final TransformOptions o = ShaderTransformChain.SDL_OPTIONS;
        final TransformOptions options = !fromZero ? o : new TransformOptions(o.samplerlessReadonlyImages(), o.clipZRemap(), o.clipDistanceBlock(), o.stripUnusedSamplers(),
            o.samplerSlots(), o.textureSlots(), o.hoistDerivatives(), o.compileOptions(), o.clipZStage(), o.injectedStages(), o.reflectedStages(), o.prewarmedStages(),
            o.numberVertexInputs(), true);
        final String source = "#version 460 core\nvoid main() {\n    int i = gl_InstanceID;\n    gl_Position = vec4(float(i));\n}\n";
        final String rewritten = ShaderTransform.transformOrNull(options, source, ShaderType.VERTEX.id, "instance", null, null).source();
        assertEquals("int i = " + expected + ";", rewritten.lines().map(String::strip).filter(line -> line.startsWith("int i")).findFirst().orElse(rewritten));
    }
}
