package com.gtnewhorizons.angelica.glsm.shader;

import org.antlr.v4.runtime.ParserRuleContext;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

public final class ConstantInts {

    public static final int MAX_PATCH_VERTICES = 32;

    private static final String MAX_PATCH_VERTICES_NAME = "gl_MaxPatchVertices";

    private final ShaderIndex index;

    public ConstantInts(ShaderIndex index) {
        this.index = index;
    }

    public @Nullable Integer value(@Nullable ParserRuleContext expression) {
        if (expression instanceof GLSLParser.Constant_expressionContext c) return constant(c);
        if (expression instanceof GLSLParser.Integer_expressionContext i) return value(i.expression());
        if (expression instanceof GLSLParser.ExpressionContext e) return e.COMMA() == null ? value(e.assignment_expression()) : null;
        if (expression instanceof GLSLParser.Assignment_expressionContext a) return value(a.constant_expression());
        if (expression instanceof GLSLParser.InitializerContext i) return value(i.assignment_expression());
        if (expression instanceof GLSLParser.Binary_expressionContext b) return binary(b);
        if (expression instanceof GLSLParser.Unary_expressionContext u) return unary(u);
        if (expression instanceof GLSLParser.Postfix_expressionContext p) return p.primary_expression() == null ? null : primary(p.primary_expression());
        return null;
    }

    private @Nullable Integer constant(GLSLParser.Constant_expressionContext c) {
        final Integer first = value(c.binary_expression());
        if (c.QUESTION() == null || first == null) return first;
        return first != 0 ? value(c.expression()) : value(c.assignment_expression());
    }

    private @Nullable Integer binary(GLSLParser.Binary_expressionContext b) {
        if (b.unary_expression() != null) return unary(b.unary_expression());
        final Integer left = value(b.binary_expression(0));
        final Integer right = value(b.binary_expression(1));
        if (left == null || right == null) return null;
        return switch (b.getChild(1).getText()) {
            case "+" -> left + right;
            case "-" -> left - right;
            case "*" -> left * right;
            case "/" -> right == 0 ? null : (Integer) (left / right);
            case "%" -> right == 0 ? null : (Integer) (left % right);
            case "<<" -> left << right;
            case ">>" -> left >> right;
            case "&" -> left & right;
            case "^" -> left ^ right;
            case "|" -> left | right;
            case "<" -> left < right ? 1 : 0;
            case ">" -> left > right ? 1 : 0;
            case "<=" -> left <= right ? 1 : 0;
            case ">=" -> left >= right ? 1 : 0;
            case "==" -> left.equals(right) ? 1 : 0;
            case "!=" -> left.equals(right) ? 0 : 1;
            case "&&" -> left & right;
            case "||" -> left | right;
            case "^^" -> left ^ right;
            default -> null;
        };
    }

    private @Nullable Integer unary(GLSLParser.Unary_expressionContext u) {
        if (u.postfix_expression() != null) return value(u.postfix_expression());
        final Integer operand = u.unary_operator() == null ? null : unary(u.unary_expression());
        if (operand == null) return null;
        return switch (u.unary_operator().getText()) {
            case "+" -> operand;
            case "-" -> -operand;
            case "~" -> ~operand;
            case "!" -> operand ^ 1;
            default -> null;
        };
    }

    private @Nullable Integer primary(GLSLParser.Primary_expressionContext p) {
        if (p.INTCONSTANT() != null) return literal(p.INTCONSTANT().getText());
        if (p.UINTCONSTANT() != null) return literal(p.UINTCONSTANT().getText());
        if (p.expression() != null) return value(p.expression());
        if (p.variable_identifier() == null) return null;
        final String name = p.variable_identifier().getText();
        if (MAX_PATCH_VERTICES_NAME.equals(name)) return MAX_PATCH_VERTICES;
        final ShaderIndex.Constant constant = index.constant(name, p);
        return constant == null ? null : value(constant.declarator().initializer());
    }

    static @Nullable Integer literal(String text) {
        try {
            return Long.decode(text.endsWith("u") || text.endsWith("U") ? text.substring(0, text.length() - 1) : text).intValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
