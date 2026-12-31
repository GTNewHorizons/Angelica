package com.gtnewhorizons.angelica.gpu.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.applyEdits;

public final class LogicOpLowering {

    public static final int MAX_LOCATIONS = 8;
    public static final String DST_SAMPLER_PREFIX = "angelica_LogicOpDst";

    private static final String MAIN_RENAME = "angelica_logicOpMain";
    private static final String SNIPPET = ShaderLoader.getShaderSource("angelica:gpu/logic_op.glsl");

    public record Lowered(String source, int slots) {}

    private record Output(String name, int location, int arrayLen, int vecSize) {}

    private LogicOpLowering() {}

    public static String lower(String preprocessedFragmentSource, long key, int program) {
        return lower(preprocessedFragmentSource, key, program, null).source;
    }

    public static Lowered lowerLinked(String preprocessedFragmentSource, long key, int program, Object2IntMap<String> linkedLocations) {
        return lower(preprocessedFragmentSource, key, program, linkedLocations);
    }

    private static Lowered lower(String preprocessedFragmentSource, long key, int program, @Nullable Object2IntMap<String> linkedLocations) {
        final GLSLParser.Translation_unitContext root = GlslTransformUtils.parseFullQuiet(preprocessedFragmentSource);
        final ShaderIndex index = new ShaderIndex(root, preprocessedFragmentSource);
        final ConstantInts constants = new ConstantInts(index);
        final List<Edit> edits = new ArrayList<>();
        final List<Output> outputs = new ArrayList<>();
        boolean renamed = false;

        for (GLSLParser.External_declarationContext ext : root.external_declaration()) {
            final GLSLParser.Function_prototypeContext main = ShaderIndex.mainPrototype(ext);
            if (main != null) {
                final Token name = main.IDENTIFIER().getSymbol();
                edits.add(new Edit(name.getStartIndex(), name.getStopIndex(), MAIN_RENAME));
                renamed |= ext.function_definition() != null;
                continue;
            }
            final GLSLParser.DeclarationContext decl = ext.declaration();
            if (decl != null && decl.function_prototype() == null) collectOutputs(decl, outputs, program, constants, linkedLocations);
        }
        if (!renamed) throw new IllegalStateException("glLogicOp lowering: program " + program + " fragment shader has no main()");

        final String[] exprByLoc = new String[MAX_LOCATIONS];
        final int[] sizeByLoc = new int[MAX_LOCATIONS];
        resolveLocations(outputs, exprByLoc, sizeByLoc, program);

        final int op = LogicOpKey.opOf(key);
        final boolean samplerless = linkedLocations != null;
        final boolean reads = !samplerless || LogicOpKey.readsDestination(op);
        if (samplerless && reads) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
        int slots = 0;
        final StringBuilder sb = new StringBuilder(applyEdits(preprocessedFragmentSource, edits));
        sb.append("\n#define ANGELICA_LOGIC_OP ").append(op).append("u\n");
        sb.append(SNIPPET).append('\n');
        for (int loc = 0; loc < MAX_LOCATIONS; loc++) {
            if (LogicOpKey.classAt(key, loc) == 0) continue;
            if (exprByLoc[loc] == null) continue;
            if (sizeByLoc[loc] == 0) throw new IllegalStateException("glLogicOp lowering: program " + program + " output at location " + loc + " is not a float vector");
            slots |= 1 << loc;
            if (reads) sb.append(samplerless ? "uniform texture2D " : "uniform sampler2D ").append(DST_SAMPLER_PREFIX).append(loc).append(";\n");
        }
        sb.append("void main() {\n    ").append(MAIN_RENAME).append("();\n");
        for (int loc = 0; loc < MAX_LOCATIONS; loc++) {
            final int cls = LogicOpKey.classAt(key, loc);
            if (cls == 0 || exprByLoc[loc] == null) continue;
            final String out = exprByLoc[loc];
            final int n = sizeByLoc[loc];
            sb.append("    ").append(out).append(" = ");
            sb.append("angelica_logicOp(").append(widen(out, n));
            sb.append(", ");
            if (reads) sb.append("texelFetch(").append(DST_SAMPLER_PREFIX).append(loc).append(", ivec2(gl_FragCoord.xy), 0)");
            else sb.append("vec4(0.0)");
            sb.append(", vec4(");
            for (int c = 0; c < 4; c++) {
                if (c > 0) sb.append(", ");
                sb.append(LogicOpKey.channelMax(cls, c));
            }
            sb.append("))").append(narrow(n)).append(";\n");
        }
        sb.append("}\n");
        return new Lowered(sb.toString(), slots);
    }

    private static void collectOutputs(GLSLParser.DeclarationContext decl, List<Output> outputs, int program, ConstantInts constants, @Nullable Object2IntMap<String> linkedLocations) {
        final GLSLParser.Init_declarator_listContext idl = decl.init_declarator_list();
        if (idl == null) return;
        final GLSLParser.Single_declarationContext single = idl.single_declaration();
        if (single == null || single.fully_specified_type() == null) return;
        final GLSLParser.Fully_specified_typeContext fst = single.fully_specified_type();
        if (fst.type_qualifier() == null) return;

        boolean isOut = false;
        int location = -1;
        int index = 0;
        for (GLSLParser.Single_type_qualifierContext stq : fst.type_qualifier().single_type_qualifier()) {
            if (stq.storage_qualifier() != null && stq.storage_qualifier().OUT() != null) isOut = true;
            final GLSLParser.Layout_qualifierContext lq = stq.layout_qualifier();
            if (lq == null) continue;
            for (GLSLParser.Layout_qualifier_idContext id : lq.layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() == null || id.constant_expression() == null) continue;
                final String qname = id.IDENTIFIER().getText();
                if (linkedLocations == null && "location".equals(qname)) location = constant(id.constant_expression(), constants, program);
                else if ("index".equals(qname)) index = constant(id.constant_expression(), constants, program);
            }
        }
        if (!isOut || index != 0) return;

        final GLSLParser.Type_specifierContext ts = fst.type_specifier();
        final int vecSize = floatVecSize(ts.type_specifier_nonarray().getText());
        final int typeArrayLen = ts.array_specifier() != null ? arrayLen(ts.array_specifier(), constants, program) : 0;

        int nextLocation = location;
        for (GLSLParser.Typeless_declarationContext td : ShaderIndex.declarators(idl)) {
            final String name = td.IDENTIFIER().getText();
            if (linkedLocations != null && !linkedLocations.containsKey(name)) continue;
            final int len = td.array_specifier() != null ? arrayLen(td.array_specifier(), constants, program) : typeArrayLen;
            outputs.add(new Output(name, linkedLocations == null ? nextLocation : linkedLocations.getInt(name), len, vecSize));
            if (nextLocation >= 0) nextLocation += Math.max(len, 1);
        }
    }

    private static void resolveLocations(List<Output> outputs, String[] exprByLoc, int[] sizeByLoc, int program) {
        int unlocated = 0;
        for (Output o : outputs) if (o.location() < 0) unlocated++;
        if (unlocated > 0 && outputs.size() > 1) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " declares " + outputs.size() + " fragment outputs without explicit locations");
        }
        for (Output o : outputs) {
            final int base = Math.max(o.location(), 0);
            final int count = Math.max(o.arrayLen(), 1);
            for (int k = 0; k < count; k++) {
                final int loc = base + k;
                if (loc >= MAX_LOCATIONS) throw new IllegalStateException("glLogicOp lowering: program " + program + " output " + o.name() + " exceeds location " + (MAX_LOCATIONS - 1));
                if (exprByLoc[loc] != null) throw new IllegalStateException("glLogicOp lowering: program " + program + " has two outputs at location " + loc);
                exprByLoc[loc] = o.arrayLen() > 0 ? o.name() + "[" + k + "]" : o.name();
                sizeByLoc[loc] = o.vecSize();
            }
        }
    }

    private static int arrayLen(GLSLParser.Array_specifierContext spec, ConstantInts constants, int program) {
        final List<GLSLParser.DimensionContext> dims = spec.dimension();
        if (dims.size() != 1 || dims.get(0).constant_expression() == null) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " has an unsized or multidimensional fragment output array");
        }
        return constant(dims.get(0).constant_expression(), constants, program);
    }

    private static int constant(ParserRuleContext expression, ConstantInts constants, int program) {
        final Integer value = constants.value(expression);
        if (value == null) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " uses '" + expression.getText() + "' in a fragment output declaration; use a constant integer expression");
        }
        return value;
    }

    private static int floatVecSize(String type) {
        return switch (type) {
            case "float" -> 1;
            case "vec2" -> 2;
            case "vec3" -> 3;
            case "vec4" -> 4;
            default -> 0;
        };
    }

    private static String widen(String expr, int n) {
        return switch (n) {
            case 1 -> "vec4(" + expr + ", 0.0, 0.0, 0.0)";
            case 2 -> "vec4(" + expr + ", 0.0, 0.0)";
            case 3 -> "vec4(" + expr + ", 0.0)";
            default -> expr;
        };
    }

    private static String narrow(int n) {
        return switch (n) {
            case 1 -> ".x";
            case 2 -> ".xy";
            case 3 -> ".xyz";
            default -> "";
        };
    }
}
