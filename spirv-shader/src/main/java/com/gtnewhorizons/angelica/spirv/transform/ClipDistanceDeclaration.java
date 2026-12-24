package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class ClipDistanceDeclaration {

    private static final String NAME = "gl_ClipDistance";

    private ClipDistanceDeclaration() {}

    public static void collectEdits(ShaderIndex index, List<Edit> edits) {
        if (index.occurrences(NAME).isEmpty() || !index.occurrences("gl_PerVertex").isEmpty() || !index.occurrences("gl_CullDistance").isEmpty()) return;
        final int size = literalSize(index.root());
        if (size > 0) declareBlock(index, "", size, edits);
        else replaceFullArray(index, edits);
    }

    private static void declareBlock(ShaderIndex index, String qualifiers, int size, List<Edit> edits) {
        final int at = startIdx(index.root().external_declaration(0));
        edits.add(new Edit(at, at - 1, "out gl_PerVertex { vec4 gl_Position; float gl_PointSize; " + qualifiers + "float " + NAME + "[" + size + "]; };\n"));
    }

    /** With all distances there is no room for the element that glslang gives a gl_CullDistance nobody names. A smaller array is left alone. */
    private static void replaceFullArray(ShaderIndex index, List<Edit> edits) {
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
            if (list == null) continue;
            final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
            final List<String> others = new ArrayList<>();
            GLSLParser.Typeless_declarationContext distances = null;
            for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) {
                if (NAME.equals(declarator.IDENTIFIER().getText())) distances = declarator;
                else others.add(index.text(declarator));
            }
            if (distances == null) continue;
            final GLSLParser.Array_specifierContext array = distances.array_specifier() != null ? distances.array_specifier() : type.type_specifier().array_specifier();
            final Integer size = array == null ? null : new ConstantInts(index).value(array.dimension(0).constant_expression());
            if (size == null || size != GLStateManager.MAX_CLIP_PLANES) return;
            final StringBuilder qualifiers = new StringBuilder();
            for (GLSLParser.Single_type_qualifierContext qualifier : type.type_qualifier().single_type_qualifier()) {
                if (!"out".equals(qualifier.getText())) qualifiers.append(index.text(qualifier)).append(' ');
            }
            declareBlock(index, qualifiers.toString(), size, edits);
            final String rest = others.isEmpty() ? "" : index.text(type) + " " + String.join(", ", others) + ";";
            edits.add(new Edit(startIdx(declaration), stopIdx(declaration), rest));
            return;
        }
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
