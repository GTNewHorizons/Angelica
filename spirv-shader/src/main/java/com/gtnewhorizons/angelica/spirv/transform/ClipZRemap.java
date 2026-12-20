package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;

public final class ClipZRemap {

    // Apple M1 mis-renders the precise z * 0.5 + w * 0.5 form: keep the sum form.
    private static final String INJECTION_STD = "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n";
    private static final String PRECISE_POSITION = "precise gl_Position;\n";

    private ClipZRemap() {}

    public static boolean collectEdits(GLSLParser.Translation_unitContext root, List<Edit> edits) {
        boolean insertPrecise = BackendOptions.precisePosition();
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            final GLSLParser.Function_definitionContext function = external.function_definition();
            if (function == null) continue;
            if (insertPrecise) {
                final int start = external.getStart().getStartIndex();
                edits.add(new Edit(start, start - 1, PRECISE_POSITION));
                insertPrecise = false;
            }
            if (function.function_prototype().IDENTIFIER() == null) continue;
            if (!"main".equals(function.function_prototype().IDENTIFIER().getText())) continue;
            final GLSLParser.Compound_statement_no_new_scopeContext body = function.compound_statement_no_new_scope();
            if (body == null || body.RIGHT_BRACE() == null) return false;
            final int idx = body.RIGHT_BRACE().getSymbol().getStartIndex();
            edits.add(new Edit(idx, idx - 1, INJECTION_STD));
            return true;
        }
        return false;
    }
}
