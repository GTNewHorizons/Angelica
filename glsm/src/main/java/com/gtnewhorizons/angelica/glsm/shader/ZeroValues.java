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
        if (struct == null) {
            final String name = index.text(base);
            if (base.type_name() != null && !index.structs().containsKey(name)) throw new UnsupportedOperationException("the type " + name + " of a stage input is not declared");
            return name;
        }
        if (struct.IDENTIFIER() == null) throw new UnsupportedOperationException("a stage input has a struct type without a name");
        return struct.IDENTIFIER().getText();
    }

    public int[] sizes(GLSLParser.@Nullable Array_specifierContext declarator, GLSLParser.@Nullable Array_specifierContext type) {
        final List<GLSLParser.DimensionContext> outer = declarator == null ? List.of() : declarator.dimension();
        final List<GLSLParser.DimensionContext> inner = type == null ? List.of() : type.dimension();
        final int[] sizes = new int[outer.size() + inner.size()];
        for (int d = 0; d < sizes.length; d++) {
            final GLSLParser.DimensionContext dimension = d < outer.size() ? outer.get(d) : inner.get(d - outer.size());
            final Integer size = constants.value(dimension.constant_expression());
            if (size == null) throw new UnsupportedOperationException("the array size " + dimension.getText() + " of a stage input is not a constant expression");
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

    public String zero(String type, int[] sizes) {
        final StringBuilder out = new StringBuilder();
        appendArray(out, type, sizes, 0, zero(type));
        return out.toString();
    }

    private String zero(String type) {
        final GLSLParser.Struct_specifierContext struct = index.structs().get(type);
        if (struct == null) return type + "(0)";
        final StringBuilder out = new StringBuilder(type).append('(');
        forEachField(struct.struct_declaration_list(), (member, field) -> {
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
