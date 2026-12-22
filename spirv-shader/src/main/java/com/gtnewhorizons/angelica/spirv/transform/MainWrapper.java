package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.antlr.v4.runtime.Token;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;

final class MainWrapper {

    private MainWrapper() {}

    static boolean appendAfterMain(ShaderIndex index, String bodyName, String epilogue, List<Edit> edits) {
        boolean defined = false;
        for (GLSLParser.External_declarationContext external : index.root().external_declaration()) {
            final GLSLParser.Function_prototypeContext prototype = ShaderIndex.mainPrototype(external);
            if (prototype == null) continue;
            final Token name = prototype.IDENTIFIER().getSymbol();
            edits.add(new Edit(name.getStartIndex(), name.getStopIndex(), bodyName));
            defined |= external.function_definition() != null;
        }
        final int end = index.source().length();
        if (defined) edits.add(new Edit(end, end - 1, "\nvoid main() {\n" + bodyName + "();\n" + epilogue + "}\n"));
        return defined;
    }
}
