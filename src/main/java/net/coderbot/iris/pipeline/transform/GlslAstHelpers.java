package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class GlslAstHelpers {

    private GlslAstHelpers() {}

    static GLSLParser.Typeless_declarationContext topLevelDeclarator(Transformer transformer, String name) {
        final GLSLParser.Typeless_declarationContext[] found = new GLSLParser.Typeless_declarationContext[1];
        transformer.mutateTree(root -> {
            for (GLSLParser.External_declarationContext external : root.external_declaration()) {
                final GLSLParser.DeclarationContext declaration = external.declaration();
                if (declaration == null || declaration.init_declarator_list() == null) continue;
                for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(declaration.init_declarator_list())) {
                    if (declarator.IDENTIFIER().getText().equals(name)) found[0] = declarator;
                }
            }
        });
        return found[0];
    }

    static void removeDeclarator(Transformer transformer, GLSLParser.Typeless_declarationContext declarator) {
        // removeVariable takes the last declaration it finds by name, which can be a pack local
        final String removed = "iris_removed_" + declarator.IDENTIFIER().getText();
        ((CommonToken) declarator.IDENTIFIER().getSymbol()).setText(removed);
        transformer.removeVariable(removed);
    }

    static void renameLocals(Transformer transformer, List<String> names) {
        transformer.mutateTree(root -> {
            for (GLSLParser.External_declarationContext external : root.external_declaration()) {
                if (external.function_definition() != null) renameLocalsWalk(external.function_definition(), names, 0);
            }
        });
    }

    private static int renameLocalsWalk(ParseTree node, List<String> names, int hidden) {
        if (node instanceof GLSLParser.Field_selectionContext) return hidden;
        int current = hidden;
        for (int i = 0, n = node.getChildCount(); i < n; i++) current = renameLocalsWalk(node.getChild(i), names, current);
        TerminalNode declared = null;
        if (node instanceof GLSLParser.Typeless_declarationContext declarator) declared = declarator.IDENTIFIER();
        else if (node instanceof GLSLParser.Parameter_declaratorContext parameter) declared = parameter.IDENTIFIER();
        else if (node instanceof GLSLParser.ConditionContext condition) declared = condition.IDENTIFIER();
        final TerminalNode identifier = node instanceof GLSLParser.Variable_identifierContext use ? use.IDENTIFIER() : declared;
        final int index = identifier == null ? -1 : names.indexOf(identifier.getText());
        if (index >= 0) {
            if (declared != null) current |= 1 << index;
            if ((current & 1 << index) != 0) ((CommonToken) identifier.getSymbol()).setText("iris_local_" + names.get(index));
        }
        final boolean opensScope = node instanceof GLSLParser.Function_definitionContext || node instanceof GLSLParser.Compound_statementContext
            || node instanceof GLSLParser.Iteration_statementContext || node instanceof GLSLParser.Selection_rest_statementContext
            || node instanceof GLSLParser.Switch_statementContext;
        return opensScope ? hidden : current;
    }

    @SuppressWarnings("unchecked")
    static <T extends ParseTree> List<T> collectAll(ParseTree root, Class<T> klass) {
        final List<T> out = new ArrayList<>();
        walk(root, klass, out);
        return out;
    }

    @SuppressWarnings("unchecked")
    static <T extends ParseTree> void walk(ParseTree node, Class<T> klass, List<T> out) {
        if (klass.isInstance(node)) out.add((T) node);
        for (int i = 0, n = node.getChildCount(); i < n; i++) {
            walk(node.getChild(i), klass, out);
        }
    }

    @SuppressWarnings("unchecked")
    static <T extends ParserRuleContext> T enclosingOfType(ParseTree node, Class<T> type) {
        ParseTree cur = node;
        while (cur != null && !type.isInstance(cur)) cur = cur.getParent();
        return (T) cur;
    }

    static boolean globalInitializersRead(Transformer transformer, Set<String> names) {
        final boolean[] read = new boolean[1];
        transformer.mutateTree(tree -> {
            int known;
            do {
                known = names.size();
                for (var external : tree.external_declaration()) {
                    final var function = external.function_definition();
                    if (function != null && containsToken(function, names)) names.add(function.function_prototype().IDENTIFIER().getText());
                }
            } while (names.size() > known);
            for (var external : tree.external_declaration()) {
                if (external.declaration() == null) continue;
                for (var declarator : collectAll(external.declaration(), GLSLParser.Typeless_declarationContext.class)) {
                    read[0] |= declarator.initializer() != null && containsToken(declarator.initializer(), names);
                }
            }
        });
        return read[0];
    }

    private static boolean containsToken(ParseTree node, Set<String> tokens) {
        if (node instanceof TerminalNode) return tokens.contains(node.getText());
        for (int i = 0; i < node.getChildCount(); i++) {
            if (containsToken(node.getChild(i), tokens)) return true;
        }
        return false;
    }

    static void collectInto(ParseTree root, List<? extends ParseTree>[] sinks, Class<?>[] types) {
        if (types.length != sinks.length) throw new IllegalArgumentException();
        collectIntoWalk(root, sinks, types);
    }

    @SuppressWarnings("unchecked")
    private static void collectIntoWalk(ParseTree node, List<? extends ParseTree>[] sinks, Class<?>[] types) {
        for (int i = 0; i < types.length; i++) {
            if (types[i].isInstance(node)) ((List<ParseTree>) sinks[i]).add(node);
        }
        for (int i = 0, n = node.getChildCount(); i < n; i++) collectIntoWalk(node.getChild(i), sinks, types);
    }

    static String extractCallName(GLSLParser.Postfix_expressionContext expr) {
        if (expr.function_call_parameters() == null) return null;
        if (expr.postfix_expression() == null) {
            return expr.type_specifier() != null ? expr.type_specifier().getText() : null;
        }
        final GLSLParser.Postfix_expressionContext inner = expr.postfix_expression();
        if (inner.primary_expression() == null) return null;
        if (inner.primary_expression().variable_identifier() == null) return null;
        return inner.primary_expression().variable_identifier().getText();
    }

    static String firstArgIdentifier(GLSLParser.Postfix_expressionContext expr) {
        final List<GLSLParser.Assignment_expressionContext> args = argsOf(expr);
        if (args.isEmpty()) return "";
        return args.get(0).getText();
    }

    static String secondArgText(GLSLParser.Postfix_expressionContext expr) {
        final List<GLSLParser.Assignment_expressionContext> args = argsOf(expr);
        if (args.size() < 2) return null;
        return args.get(1).getText();
    }

    static List<GLSLParser.Assignment_expressionContext> argsOf(GLSLParser.Postfix_expressionContext expr) {
        final GLSLParser.Function_call_parametersContext params = expr.function_call_parameters();
        if (params == null) return List.of();
        return params.assignment_expression();
    }

    static void replaceNode(ParseTree oldNode, ParseTree newNode) {
        if (!(oldNode instanceof ParserRuleContext oldCtx)) return;
        if (!(newNode instanceof ParserRuleContext newCtx)) return;
        if (!(oldCtx.parent instanceof ParserRuleContext parentCtx)) return;
        final int idx = parentCtx.children.indexOf(oldCtx);
        if (idx < 0) return;
        newCtx.parent = parentCtx;
        parentCtx.children.set(idx, newCtx);
    }

    static boolean deleteStatementContaining(ParseTree expr) {
        final GLSLParser.StatementContext stmt = enclosingOfType(expr, GLSLParser.StatementContext.class);
        if (stmt == null) return false;
        if (!(stmt.parent instanceof ParserRuleContext parent) || parent.children == null) return false;
        final var empty = ShaderParser.parseSnippet(";", GLSLParser::statement);
        if (empty == null) return parent.children.remove(stmt);
        final int idx = parent.children.indexOf(stmt);
        if (idx < 0) return false;
        empty.parent = parent;
        parent.children.set(idx, empty);
        return true;
    }

    static String zeroLiteralFor(String imageGlslType) {
        return switch (componentTypeFor(imageGlslType)) {
            case "ivec4" -> "ivec4(0)";
            case "uvec4" -> "uvec4(0u)";
            default -> "vec4(0.0)";
        };
    }

    static String componentTypeFor(String imageGlslType) {
        if (imageGlslType == null) return "vec4";
        if (imageGlslType.startsWith("iimage")) return "ivec4";
        if (imageGlslType.startsWith("uimage")) return "uvec4";
        return "vec4";
    }
}
