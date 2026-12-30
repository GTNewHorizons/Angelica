package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class ClipZRemap {

    // Apple M1 mis-renders the precise z * 0.5 + w * 0.5 form: keep the sum form.
    private static final String INJECTION_STD = "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n";
    private static final String PRECISE_POSITION = "precise gl_Position;\n";
    private static final String BODY = "angelica_clip_z_body";
    private static final String[] EMIT_CALLS = { "EmitVertex", "EmitStreamVertex" };

    private ClipZRemap() {}

    public static boolean collectEdits(ShaderIndex index, ShaderType stage, List<Edit> edits) {
        final GLSLParser.Translation_unitContext root = index.root();
        if (BackendOptions.precisePosition()) insertPrecise(root, edits);
        if (stage == ShaderType.GEOMETRY) return insertBeforeEmits(index, INJECTION_STD, edits);
        return mainMayReturnEarly(index) ? MainWrapper.appendAfterMain(index, BODY, INJECTION_STD, edits) : remapAtMainEnd(root, edits);
    }

    private static void insertPrecise(GLSLParser.Translation_unitContext root, List<Edit> edits) {
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            if (external.function_definition() == null) continue;
            final int start = external.getStart().getStartIndex();
            edits.add(new Edit(start, start - 1, PRECISE_POSITION));
            return;
        }
    }

    private static boolean mainMayReturnEarly(ShaderIndex index) {
        if (index.directives().identifiers().contains("return")) return true;
        for (GLSLParser.External_declarationContext external : index.root().external_declaration()) {
            if (external.function_definition() != null && ShaderIndex.mainPrototype(external) != null && returns(external.function_definition())) return true;
        }
        return false;
    }

    private static boolean returns(ParseTree node) {
        if (node instanceof GLSLParser.Jump_statementContext jump) return jump.RETURN() != null;
        for (int i = 0; i < node.getChildCount(); i++) if (returns(node.getChild(i))) return true;
        return false;
    }

    private static boolean remapAtMainEnd(GLSLParser.Translation_unitContext root, List<Edit> edits) {
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            final GLSLParser.Function_definitionContext function = external.function_definition();
            if (function == null) continue;
            if (ShaderIndex.mainPrototype(external) == null) continue;
            final GLSLParser.Compound_statement_no_new_scopeContext body = function.compound_statement_no_new_scope();
            if (body == null || body.RIGHT_BRACE() == null) return false;
            final int idx = body.RIGHT_BRACE().getSymbol().getStartIndex();
            edits.add(new Edit(idx, idx - 1, INJECTION_STD));
            return true;
        }
        return false;
    }

    static boolean insertBeforeEmits(ShaderIndex index, String code, List<Edit> edits) {
        boolean found = false;
        for (String name : EMIT_CALLS) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(name)) {
                final ParserRuleContext statement = enclosingStatement(call);
                if (statement == null) continue;
                final int start = startIdx(statement);
                final int stop = stopIdx(statement);
                edits.add(new Edit(start, start - 1, "{ " + code));
                edits.add(new Edit(stop + 1, stop, " }"));
                found = true;
            }
        }
        return found;
    }

    private static ParserRuleContext enclosingStatement(ParserRuleContext node) {
        for (ParserRuleContext p = node; p != null; p = p.getParent()) {
            if (p instanceof GLSLParser.Simple_statementContext) return p;
        }
        return null;
    }
}
