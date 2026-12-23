package com.gtnewhorizons.angelica.glsm.shader;

import org.antlr.v4.runtime.ParserRuleContext;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class ConstantValues {

    enum Kind { BOOL, INT, UINT, FLOAT }

    private static final int NOT_ARRAY = 0;
    private static final int UNSIZED = -1;

    record Type(Kind kind, int rows, int columns, int length) {
        private int components() {
            return rows * columns;
        }

        private boolean isScalar() {
            return length == NOT_ARRAY && components() == 1;
        }

        private Type withLength(int other) {
            return new Type(kind, rows, columns, other);
        }
    }

    /** Raw 32-bit components, matrices column by column, unpadded. */
    record Value(Type type, int[] words) {}

    private final ShaderIndex index;
    private final ConstantInts ints;

    ConstantValues(ShaderIndex index) {
        this.index = index;
        this.ints = new ConstantInts(index);
    }

    @Nullable Value initialValue(GLSLParser.Type_specifierContext specifier, GLSLParser.Typeless_declarationContext declarator) {
        final Type type = type(specifier, declarator.array_specifier());
        return type == null ? null : widen(value(declarator.initializer().assignment_expression()), type);
    }

    private @Nullable Type type(GLSLParser.Type_specifierContext specifier, GLSLParser.@Nullable Array_specifierContext declarator) {
        final Type element = elementType(specifier.type_specifier_nonarray().getText());
        if (element == null) return null;
        final List<GLSLParser.DimensionContext> dimensions = new ArrayList<>(1);
        if (declarator != null) dimensions.addAll(declarator.dimension());
        if (specifier.array_specifier() != null) dimensions.addAll(specifier.array_specifier().dimension());
        if (dimensions.isEmpty()) return element;
        if (dimensions.size() > 1) return null;
        final GLSLParser.Constant_expressionContext size = dimensions.get(0).constant_expression();
        if (size == null) return element.withLength(UNSIZED);
        final Integer length = ints.value(size);
        return length == null || length <= 0 ? null : element.withLength(length);
    }

    private static @Nullable Type elementType(String name) {
        return switch (name) {
            case "float" -> vector(Kind.FLOAT, 1);
            case "vec2" -> vector(Kind.FLOAT, 2);
            case "vec3" -> vector(Kind.FLOAT, 3);
            case "vec4" -> vector(Kind.FLOAT, 4);
            case "int" -> vector(Kind.INT, 1);
            case "ivec2" -> vector(Kind.INT, 2);
            case "ivec3" -> vector(Kind.INT, 3);
            case "ivec4" -> vector(Kind.INT, 4);
            case "uint" -> vector(Kind.UINT, 1);
            case "uvec2" -> vector(Kind.UINT, 2);
            case "uvec3" -> vector(Kind.UINT, 3);
            case "uvec4" -> vector(Kind.UINT, 4);
            case "bool" -> vector(Kind.BOOL, 1);
            case "bvec2" -> vector(Kind.BOOL, 2);
            case "bvec3" -> vector(Kind.BOOL, 3);
            case "bvec4" -> vector(Kind.BOOL, 4);
            case "mat2", "mat2x2" -> matrix(2, 2);
            case "mat2x3" -> matrix(2, 3);
            case "mat2x4" -> matrix(2, 4);
            case "mat3x2" -> matrix(3, 2);
            case "mat3", "mat3x3" -> matrix(3, 3);
            case "mat3x4" -> matrix(3, 4);
            case "mat4x2" -> matrix(4, 2);
            case "mat4x3" -> matrix(4, 3);
            case "mat4", "mat4x4" -> matrix(4, 4);
            default -> null;
        };
    }

    private static Type vector(Kind kind, int rows) {
        return new Type(kind, rows, 1, NOT_ARRAY);
    }

    private static Type matrix(int columns, int rows) {
        return new Type(Kind.FLOAT, rows, columns, NOT_ARRAY);
    }

    private static @Nullable Value widen(@Nullable Value value, Type type) {
        if (value == null) return null;
        final Type from = value.type;
        if (from.rows != type.rows || from.columns != type.columns || from.length != type.length && !(type.length == UNSIZED && from.length > 0)) return null;
        if (from.kind == type.kind) return value;
        return from.kind == Kind.BOOL || from.kind.compareTo(type.kind) > 0 ? null : convert(value, type.kind);
    }

    private static Value convert(Value value, Kind to) {
        final Type from = value.type;
        if (from.kind == to) return value;
        final int[] words = new int[value.words.length];
        for (int i = 0; i < words.length; i++) words[i] = convert(value.words[i], from.kind, to);
        return new Value(new Type(to, from.rows, from.columns, from.length), words);
    }

    private static int convert(int word, Kind from, Kind to) {
        return switch (to) {
            case FLOAT -> Float.floatToRawIntBits(from == Kind.UINT ? (float) (word & 0xFFFFFFFFL) : (float) word);
            case BOOL -> (from == Kind.FLOAT ? Float.intBitsToFloat(word) != 0f : word != 0) ? 1 : 0;
            case INT -> from == Kind.FLOAT ? (int) Float.intBitsToFloat(word) : word;
            case UINT -> from == Kind.FLOAT ? (int) (long) Float.intBitsToFloat(word) : word;
        };
    }

    private @Nullable Value value(@Nullable ParserRuleContext expression) {
        if (expression instanceof GLSLParser.ExpressionContext e) return e.COMMA() == null ? value(e.assignment_expression()) : null;
        if (expression instanceof GLSLParser.Assignment_expressionContext a) return value(a.constant_expression());
        if (expression instanceof GLSLParser.Constant_expressionContext c) return c.QUESTION() == null ? value(c.binary_expression()) : null;
        if (expression instanceof GLSLParser.Binary_expressionContext b) return value(b.unary_expression());
        if (expression instanceof GLSLParser.Unary_expressionContext u) return u.postfix_expression() != null ? postfix(u.postfix_expression()) : negated(u);
        return null;
    }

    private @Nullable Value negated(GLSLParser.Unary_expressionContext u) {
        final Value operand = u.unary_operator() == null || u.unary_operator().DASH() == null ? null : value(u.unary_expression());
        if (operand == null || operand.type.length != NOT_ARRAY || operand.type.kind == Kind.BOOL) return null;
        final int[] words = new int[operand.words.length];
        for (int i = 0; i < words.length; i++) {
            words[i] = operand.type.kind == Kind.FLOAT ? Float.floatToRawIntBits(-Float.intBitsToFloat(operand.words[i])) : -operand.words[i];
        }
        return new Value(operand.type, words);
    }

    private @Nullable Value postfix(GLSLParser.Postfix_expressionContext p) {
        if (p.primary_expression() != null) return primary(p.primary_expression());
        if (p.type_specifier() == null || p.function_call_parameters() == null) return null;
        final Type type = type(p.type_specifier(), null);
        if (type == null) return null;
        final List<Value> arguments = new ArrayList<>();
        for (GLSLParser.Assignment_expressionContext argument : p.function_call_parameters().assignment_expression()) {
            final Value value = value(argument);
            if (value == null) return null;
            arguments.add(value);
        }
        if (arguments.isEmpty()) return null;
        return type.length == NOT_ARRAY ? construct(type, arguments) : constructArray(type, arguments);
    }

    private static @Nullable Value constructArray(Type type, List<Value> arguments) {
        if (type.length != UNSIZED && type.length != arguments.size()) return null;
        final Type element = type.withLength(NOT_ARRAY);
        final int[] words = new int[arguments.size() * element.components()];
        int at = 0;
        for (Value argument : arguments) {
            final Value widened = widen(argument, element);
            if (widened == null) return null;
            System.arraycopy(widened.words, 0, words, at, widened.words.length);
            at += widened.words.length;
        }
        return new Value(type.withLength(arguments.size()), words);
    }

    private static @Nullable Value construct(Type type, List<Value> arguments) {
        final int[] words = new int[type.components()];
        final Value first = convert(arguments.get(0), type.kind);
        if (arguments.size() == 1 && first.type.isScalar()) {
            if (type.columns == 1) Arrays.fill(words, first.words[0]);
            else for (int d = 0; d < Math.min(type.columns, type.rows); d++) words[d * type.rows + d] = first.words[0];
            return new Value(type, words);
        }
        int at = 0;
        for (Value argument : arguments) {
            if (argument.type.length != NOT_ARRAY || type.columns > 1 && argument.type.columns > 1) return null;
            final Value converted = convert(argument, type.kind);
            for (int i = 0; i < converted.words.length && at < words.length; i++) words[at++] = converted.words[i];
        }
        return at == words.length ? new Value(type, words) : null;
    }

    private @Nullable Value primary(GLSLParser.Primary_expressionContext p) {
        if (p.TRUE() != null) return scalar(Kind.BOOL, 1);
        if (p.FALSE() != null) return scalar(Kind.BOOL, 0);
        if (p.INTCONSTANT() != null) return scalar(Kind.INT, ConstantInts.literal(p.INTCONSTANT().getText()));
        if (p.UINTCONSTANT() != null) return scalar(Kind.UINT, ConstantInts.literal(p.UINTCONSTANT().getText()));
        if (p.FLOATCONSTANT() != null) return scalar(Kind.FLOAT, Float.floatToRawIntBits(Float.parseFloat(p.FLOATCONSTANT().getText())));
        if (p.expression() != null) return value(p.expression());
        final ShaderIndex.Constant constant = p.variable_identifier() == null ? null : index.constant(p.variable_identifier().getText(), p);
        return constant == null ? null : initialValue(constant.type(), constant.declarator());
    }

    private static @Nullable Value scalar(Kind kind, @Nullable Integer word) {
        return word == null ? null : new Value(vector(kind, 1), new int[] {word});
    }
}
