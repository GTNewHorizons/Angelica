package com.gtnewhorizons.angelica.glsm.shader;

import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.function.BiConsumer;

public final class ZeroValues {

    private final ShaderIndex index;
    private final ConstantInts constants;

    public ZeroValues(ShaderIndex index, ConstantInts constants) {
        this.index = index;
        this.constants = constants;
    }

    public String typeName(GLSLParser.Type_specifierContext type) {
        final GLSLParser.Type_specifier_nonarrayContext base = type.type_specifier_nonarray();
        final GLSLParser.Struct_specifierContext struct = base.struct_specifier();
        if (struct == null && base.type_name() == null) return base.getText();
        final String name = struct == null ? base.getText() : struct.IDENTIFIER() == null ? null : struct.IDENTIFIER().getText();
        if (!index.structs().containsKey(name)) throw new UnsupportedOperationException("the type " + base.getText() + " is not a struct declared at global scope");
        return name;
    }

    public int[] sizes(GLSLParser.@Nullable Array_specifierContext declarator, GLSLParser.@Nullable Array_specifierContext type) {
        return sizes(declarator, type, null);
    }

    public int[] sizes(GLSLParser.@Nullable Array_specifierContext declarator, GLSLParser.@Nullable Array_specifierContext type, @Nullable Integer unsizedOuter) {
        final List<GLSLParser.DimensionContext> outer = declarator == null ? List.of() : declarator.dimension();
        final List<GLSLParser.DimensionContext> inner = type == null ? List.of() : type.dimension();
        final int[] sizes = new int[outer.size() + inner.size()];
        for (int d = 0; d < sizes.length; d++) {
            final GLSLParser.DimensionContext dimension = d < outer.size() ? outer.get(d) : inner.get(d - outer.size());
            final Integer size = d == 0 && dimension.constant_expression() == null ? unsizedOuter : constants.value(dimension.constant_expression());
            if (size == null) throw new UnsupportedOperationException("the array size " + dimension.getText() + " is not a constant expression");
            sizes[d] = size;
        }
        return sizes;
    }

    public int[] sizes(GLSLParser.Struct_declarationContext member, GLSLParser.Struct_declaratorContext field) {
        return sizes(field.array_specifier(), member.type_specifier().array_specifier());
    }

    public static StringBuilder appendDimensions(StringBuilder out, int[] sizes, int from) {
        for (int d = from; d < sizes.length; d++) out.append('[').append(sizes[d]).append(']');
        return out;
    }

    public void appendZeroGlobal(StringBuilder out, String type, String name, int[] sizes) {
        appendDimensions(out.append(type).append(' ').append(name), sizes, 0).append(" = ").append(zero(type, sizes)).append("; ");
    }

    public String zero(String type, int[] sizes) {
        final StringBuilder out = new StringBuilder();
        appendArray(out, type, sizes, 0, zero(type));
        return out.toString();
    }

    public String zero(String struct, GLSLParser.Struct_declaration_listContext members, int[] sizes) {
        final StringBuilder out = new StringBuilder();
        appendArray(out, struct, sizes, 0, zero(struct, members));
        return out.toString();
    }

    public String zero(String type) {
        final GLSLParser.Struct_specifierContext struct = index.structs().get(type);
        return struct == null ? type + "(0)" : zero(type, struct.struct_declaration_list());
    }

    private String zero(String struct, GLSLParser.Struct_declaration_listContext members) {
        final StringBuilder out = new StringBuilder(struct).append('(');
        forEachField(members, (member, field) -> {
            if (out.charAt(out.length() - 1) != '(') out.append(", ");
            out.append(zero(typeName(member.type_specifier()), sizes(member, field)));
        });
        return out.append(')').toString();
    }

    private static void appendArray(StringBuilder out, String type, int[] sizes, int from, String element) {
        if (from == sizes.length) {
            out.append(element);
            return;
        }
        appendDimensions(out.append(type), sizes, from).append('(');
        for (int i = 0; i < sizes[from]; i++) {
            if (i > 0) out.append(", ");
            appendArray(out, type, sizes, from + 1, element);
        }
        out.append(')');
    }

    public static void forEachField(GLSLParser.Struct_declaration_listContext members, BiConsumer<GLSLParser.Struct_declarationContext, GLSLParser.Struct_declaratorContext> body) {
        for (GLSLParser.Struct_declarationContext member : members.struct_declaration()) {
            for (GLSLParser.Struct_declaratorContext field : member.struct_declarator_list().struct_declarator()) body.accept(member, field);
        }
    }
}
