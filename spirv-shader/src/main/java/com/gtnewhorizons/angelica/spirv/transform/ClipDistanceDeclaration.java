package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;

public final class ClipDistanceDeclaration {

    private static final String NAME = "gl_ClipDistance";

    private ClipDistanceDeclaration() {}

    public static void collectEdits(ShaderIndex index, List<Edit> edits) {
        if (index.occurrences(NAME).isEmpty() || !index.occurrences("gl_PerVertex").isEmpty() || !index.occurrences("gl_CullDistance").isEmpty()) return;
        final int size = literalSize(index.root());
        if (size <= 0) return;
        final List<GLSLParser.External_declarationContext> externals = index.root().external_declaration();
        if (externals.isEmpty()) return;
        final int at = startIdx(externals.get(0));
        edits.add(new Edit(at, at - 1, "out gl_PerVertex { vec4 gl_Position; float gl_PointSize; float " + NAME + "[" + size + "]; };\n"));
    }

    private static int literalSize(ParseTree node) {
        if (node instanceof TerminalNode terminal) {
            return NAME.equals(terminal.getText()) ? sizeOfUse(terminal) : 0;
        }
        int size = 0;
        for (int i = 0, n = node.getChildCount(); i < n; i++) {
            final int child = literalSize(node.getChild(i));
            if (child < 0) return -1;
            size = Math.max(size, child);
        }
        return size;
    }

    private static int sizeOfUse(TerminalNode use) {
        final ParseTree identifier = use.getParent();
        final ParseTree primary = identifier == null ? null : identifier.getParent();
        if (!(identifier instanceof GLSLParser.Variable_identifierContext) || !(primary instanceof GLSLParser.Primary_expressionContext)) return -1;
        final ParseTree base = primary.getParent();
        if (!(base instanceof GLSLParser.Postfix_expressionContext) || !(base.getParent() instanceof GLSLParser.Postfix_expressionContext access)) return -1;
        if (access.LEFT_BRACKET() == null || access.postfix_expression() != base || access.integer_expression() == null) return -1;
        final Token index = access.integer_expression().getStart();
        if (index != access.integer_expression().getStop() || index.getType() != GLSLLexer.INTCONSTANT) return -1;
        final int literal;
        try {
            literal = Integer.decode(index.getText());
        } catch (NumberFormatException e) {
            return -1;
        }
        return literal < GLStateManager.MAX_CLIP_PLANES ? literal + 1 : -1;
    }
}
