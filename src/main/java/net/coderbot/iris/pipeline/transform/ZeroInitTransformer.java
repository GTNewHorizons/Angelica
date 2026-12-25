package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import net.coderbot.iris.Iris;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class ZeroInitTransformer {

    private final GLSLParser.Translation_unitContext root;
    private ZeroValues zeros;

    private ZeroInitTransformer(GLSLParser.Translation_unitContext root) {
        this.root = root;
    }

    static void transformGrouped(Map<PatchShaderType, Transformer> trees) {
        for (Transformer t : trees.values()) {
            if (t != null) transform(t);
        }
    }

    static void transform(Transformer transformer) {
        transformer.mutateTree(tree -> new ZeroInitTransformer(tree).walk(tree));
    }

    private void walk(ParseTree node) {
        if (node instanceof GLSLParser.ExpressionContext) return;
        if (node instanceof GLSLParser.DeclarationContext declaration) initialize(declaration.init_declarator_list());
        else for (int i = 0, n = node.getChildCount(); i < n; i++) walk(node.getChild(i));
    }

    private void initialize(GLSLParser.Init_declarator_listContext list) {
        if (list == null) return;
        final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
        if (type == null || type.type_qualifier() != null) return;
        final GLSLParser.Type_specifierContext specifier = type.type_specifier();
        if (specifier.array_specifier() != null) return;

        String zero = null;
        for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) {
            if (declarator.initializer() != null || declarator.array_specifier() != null) continue;
            if (zero == null) {
                zero = zero(specifier);
                if (zero == null) return;
            }
            GlslAstHelpers.replaceNode(declarator, ShaderParser.parseSnippet(declarator.IDENTIFIER().getText() + " = " + zero, GLSLParser::typeless_declaration));
        }
    }

    private String zero(GLSLParser.Type_specifierContext specifier) {
        final GLSLParser.Type_specifier_nonarrayContext base = specifier.type_specifier_nonarray();
        if (base.struct_specifier() == null && base.type_name() == null) return base.getText() + "(0)";
        if (zeros == null) zeros = structZeros();
        try {
            return zeros.zero(zeros.typeName(specifier));
        } catch (UnsupportedOperationException e) {
            Iris.logger.debug("Left a variable of type {} unset: {}", base.getText(), e.getMessage());
            return null;
        }
    }

    private ZeroValues structZeros() {
        final ShaderIndex index = new ShaderIndex(root, "");
        // A struct's constructor cannot be called where another declaration reuses its name, so such structs are dropped.
        dropReusedNames(root, index.structs(), new HashSet<>());
        return new ZeroValues(index, new ConstantInts(index));
    }

    private static void dropReusedNames(ParseTree node, Map<String, GLSLParser.Struct_specifierContext> structs, Set<String> specified) {
        TerminalNode reused = null;
        if (node instanceof GLSLParser.Typeless_declarationContext variable) reused = variable.IDENTIFIER();
        else if (node instanceof GLSLParser.Parameter_declaratorContext parameter) reused = parameter.IDENTIFIER();
        else if (node instanceof GLSLParser.Struct_specifierContext struct && struct.IDENTIFIER() != null && !specified.add(struct.IDENTIFIER().getText())) reused = struct.IDENTIFIER();
        if (reused != null) structs.remove(reused.getText());
        for (int i = 0, n = node.getChildCount(); i < n; i++) dropReusedNames(node.getChild(i), structs, specified);
    }
}
