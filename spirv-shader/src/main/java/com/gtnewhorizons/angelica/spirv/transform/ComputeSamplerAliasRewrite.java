package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.applyEdits;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class ComputeSamplerAliasRewrite {

    private static final String CLONE_INFIX = "AngelicaAlias";
    private static final String OTHER = "";
    private static final Set<String> FETCH_DIMENSIONS = Set.of("1D", "2D", "3D", "1DArray", "2DArray");

    public record Alias(String sampler, String image, String format) {}

    public record Result(@Nullable String source, @Nullable String sampler, @Nullable String reason) {}

    private record Param(String name, String type, GLSLParser.Parameter_declarationContext decl) {}

    private record Function(String name, GLSLParser.Function_definitionContext def, List<Param> params, int start, int stop) {
        int paramIndex(String identifier) {
            for (int i = 0; i < params.size(); i++) {
                if (params.get(i).name().equals(identifier)) return i;
            }
            return -1;
        }
    }

    private record Call(GLSLParser.Postfix_expressionContext ctx, String callee, List<GLSLParser.Assignment_expressionContext> args, @Nullable Function enclosing) {}

    private record ArgRef(Call call, int index) {}

    private record Clone(Function function, TreeMap<Integer, String> binding, String name) {}

    private static final class Unprovable extends RuntimeException {
        final String sampler;

        Unprovable(String sampler, String reason) {
            super(reason, null, false, false);
            this.sampler = sampler;
        }
    }

    private final String source;
    private final ShaderIndex index;
    private final Map<String, Alias> aliasBySampler = new LinkedHashMap<>();
    private final Map<String, Function> functions = new HashMap<>();
    private final Set<String> ambiguousFunctions = new HashSet<>();
    private final List<Function> functionList = new ArrayList<>();
    private final List<Call> calls = new ArrayList<>();
    private final Int2ObjectOpenHashMap<ArgRef> argAt = new Int2ObjectOpenHashMap<>();
    private final Map<String, Set<String>> originsMemo = new HashMap<>();
    private final Set<String> originsInProgress = new HashSet<>();
    private final Set<String> checkedParams = new HashSet<>();
    private final Map<String, Clone> clones = new LinkedHashMap<>();
    private final ArrayDeque<Clone> pendingClones = new ArrayDeque<>();

    private ComputeSamplerAliasRewrite(String source, GLSLParser.Translation_unitContext root, List<Alias> aliases) {
        this.source = source;
        this.index = new ShaderIndex(root, source);
        for (Alias alias : aliases) aliasBySampler.put(alias.sampler(), alias);
    }

    public static Result rewrite(String preprocessedComputeSource, List<Alias> aliases) {
        final String first = aliases.get(0).sampler();
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(preprocessedComputeSource);
        } catch (RuntimeException e) {
            return new Result(null, first, "the compute source did not parse: " + e.getMessage());
        }
        try {
            return new Result(new ComputeSamplerAliasRewrite(preprocessedComputeSource, root, aliases).run(), null, null);
        } catch (Unprovable u) {
            return new Result(null, u.sampler, u.getMessage());
        }
    }

    private String run() {
        collectFunctions();
        for (GLSLParser.External_declarationContext external : index.root().external_declaration()) {
            final GLSLParser.Function_definitionContext def = external.function_definition();
            collectCalls(external, def != null ? functionOf(def) : null);
        }
        final Map<String, TextureDeclarations.Declaration> declarations = new HashMap<>();
        for (TextureDeclarations.Declaration decl : TextureDeclarations.collect(index)) {
            for (String name : decl.names()) declarations.put(name, decl);
        }

        final List<Edit> edits = new ArrayList<>();
        final Set<String> rewrittenImages = new HashSet<>();
        for (Alias alias : aliasBySampler.values()) {
            final TextureDeclarations.Declaration samplerDecl = checkSampler(alias, declarations);
            checkGlobalUses(alias, samplerDecl);
            checkImageNotShadowed(alias, index.root());
            edits.add(new Edit(samplerDecl.start(), samplerDecl.stop(), ""));
            if (rewrittenImages.add(alias.image())) rewriteImageDeclaration(alias, edits);
        }

        for (Call call : calls) addCallEdits(call, null, edits);
        final Map<Function, StringBuilder> clonesAfter = new LinkedHashMap<>();
        while (!pendingClones.isEmpty()) {
            final Clone clone = pendingClones.poll();
            clonesAfter.computeIfAbsent(clone.function(), f -> new StringBuilder()).append('\n').append(cloneText(clone));
        }
        for (Map.Entry<Function, StringBuilder> e : clonesAfter.entrySet()) {
            final int after = e.getKey().stop() + 1;
            edits.add(new Edit(after, after - 1, e.getValue().toString()));
        }
        return applyEdits(source, edits);
    }

    private void collectFunctions() {
        final Set<String> prototyped = new HashSet<>();
        for (GLSLParser.External_declarationContext external : index.root().external_declaration()) {
            final GLSLParser.Function_definitionContext def = external.function_definition();
            if (def == null) {
                final GLSLParser.DeclarationContext decl = external.declaration();
                if (decl != null && decl.function_prototype() != null && decl.function_prototype().IDENTIFIER() != null) {
                    prototyped.add(decl.function_prototype().IDENTIFIER().getText());
                }
                continue;
            }
            final GLSLParser.Function_prototypeContext proto = def.function_prototype();
            if (proto.IDENTIFIER() == null) continue;
            final List<Param> params = new ArrayList<>();
            if (proto.function_parameters() != null) {
                for (GLSLParser.Parameter_declarationContext p : proto.function_parameters().parameter_declaration()) {
                    final GLSLParser.Parameter_declaratorContext d = p.parameter_declarator();
                    params.add(d != null ? new Param(d.IDENTIFIER().getText(), d.type_specifier().getText(), p) : new Param("", p.getText(), p));
                }
            }
            final Function f = new Function(proto.IDENTIFIER().getText(), def, params, startIdx(def), stopIdx(def));
            functionList.add(f);
            if (functions.putIfAbsent(f.name(), f) != null) ambiguousFunctions.add(f.name());
        }
        ambiguousFunctions.addAll(prototyped);
        for (String name : ambiguousFunctions) functions.remove(name);
    }

    private void collectCalls(ParseTree node, @Nullable Function enclosing) {
        if (node instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_PAREN() != null) {
            final GLSLParser.Function_call_parametersContext params = p.function_call_parameters();
            final List<GLSLParser.Assignment_expressionContext> args = params != null ? params.assignment_expression() : List.of();
            final Call call = new Call(p, ShaderIndex.calleeName(p), args, enclosing);
            calls.add(call);
            for (int i = 0; i < args.size(); i++) {
                final GLSLParser.Assignment_expressionContext arg = args.get(i);
                if (arg.getStart() == arg.getStop()) argAt.put(arg.getStart().getStartIndex(), new ArgRef(call, i));
            }
        }
        for (int i = 0, n = node.getChildCount(); i < n; i++) collectCalls(node.getChild(i), enclosing);
    }

    private TextureDeclarations.Declaration checkSampler(Alias alias, Map<String, TextureDeclarations.Declaration> declarations) {
        final String s = alias.sampler();
        final TextureDeclarations.Declaration samplerDecl = declarations.get(s);
        if (samplerDecl == null || !samplerDecl.sampler()) throw new Unprovable(s, "it is not declared as a global sampler");
        if (samplerDecl.names().size() != 1 || samplerDecl.array() || samplerDecl.declarators().get(0).array_specifier() != null) {
            throw new Unprovable(s, "it is an array or shares its declaration");
        }
        final TextureDeclarations.Declaration imageDecl = declarations.get(alias.image());
        if (imageDecl == null || imageDecl.sampler() || imageDecl.names().size() != 1 || imageDecl.array() || imageDecl.declarators().get(0).array_specifier() != null) {
            throw new Unprovable(s, "image '" + alias.image() + "' is not a single non-array image declaration");
        }
        final String samplerType = samplerDecl.type().getText();
        final int at = samplerType.indexOf("sampler");
        final String dimension = samplerType.substring(at + "sampler".length());
        final String expected = samplerType.substring(0, at) + "image" + dimension;
        if (!FETCH_DIMENSIONS.contains(dimension) || !expected.equals(imageDecl.type().getText())) {
            throw new Unprovable(s, samplerType + " cannot be read through " + imageDecl.type().getText() + " '" + alias.image() + "'");
        }
        return samplerDecl;
    }

    private void checkGlobalUses(Alias alias, TextureDeclarations.Declaration samplerDecl) {
        final String s = alias.sampler();
        for (Token tok : index.occurrences(s)) {
            final int at = tok.getStartIndex();
            if (at >= samplerDecl.start() && at <= samplerDecl.stop()) continue;
            final Function enclosing = enclosingFunction(at);
            if (enclosing != null && enclosing.paramIndex(s) >= 0) continue;
            classify(tok, s);
        }
    }

    private void checkImageNotShadowed(Alias alias, ParseTree node) {
        final TerminalNode name = node instanceof GLSLParser.Typeless_declarationContext d ? d.IDENTIFIER()
            : node instanceof GLSLParser.Parameter_declaratorContext p ? p.IDENTIFIER() : null;
        if (name != null && alias.image().equals(name.getText()) && enclosingFunction(name.getSymbol().getStartIndex()) != null) {
            throw new Unprovable(alias.sampler(), "a function declares a variable or parameter named after image '" + alias.image() + "'");
        }
        for (int i = 0, n = node.getChildCount(); i < n; i++) checkImageNotShadowed(alias, node.getChild(i));
    }

    private void classify(Token tok, String sampler) {
        final ArgRef ref = argAt.get(tok.getStartIndex());
        if (ref == null) throw new Unprovable(sampler, "it is used in an expression other than a call argument");
        final Call call = ref.call();
        final List<GLSLParser.Assignment_expressionContext> args = call.args();
        switch (call.callee()) {
            case "texelFetch", "textureSize" -> {
                if (ref.index() != 0 || !StorageImageReads.isLevelZeroRead(call.callee(), args)) {
                    throw new Unprovable(sampler, call.callee() + " reads it with a lod other than the literal 0");
                }
            }
            default -> {
                final Function g = functions.get(call.callee());
                if (g == null) {
                    throw new Unprovable(sampler, ambiguousFunctions.contains(call.callee())
                        ? "it is passed to " + call.callee() + "(), which is overloaded or forward-declared"
                        : "it is used with " + call.callee() + "()");
                }
                if (ref.index() >= g.params().size() || !isSamplerType(g.params().get(ref.index()).type())) {
                    throw new Unprovable(sampler, "it is passed to " + g.name() + "() as a non-sampler argument");
                }
                for (String origin : origins(g, ref.index())) {
                    if (!aliasBySampler.containsKey(origin)) {
                        throw new Unprovable(sampler, "it is passed to " + g.name() + "(), whose parameter '" + g.params().get(ref.index()).name() + "' also receives another sampler");
                    }
                }
                checkParamUses(g, ref.index(), sampler);
            }
        }
    }

    private void checkParamUses(Function f, int k, String sampler) {
        if (!checkedParams.add(f.name() + '#' + k)) return;
        final Param p = f.params().get(k);
        if (p.name().equals(aliasBySampler.get(sampler).image())) throw new Unprovable(sampler, f.name() + "() names a parameter after image '" + p.name() + "'");
        final int declStart = startIdx(p.decl());
        final int declStop = stopIdx(p.decl());
        for (Token tok : index.occurrences(p.name())) {
            final int at = tok.getStartIndex();
            if (at < f.start() || at > f.stop() || at >= declStart && at <= declStop) continue;
            classify(tok, sampler);
        }
    }

    private Set<String> origins(Function f, int k) {
        final String key = f.name() + '#' + k;
        final Set<String> memo = originsMemo.get(key);
        if (memo != null) return memo;
        if (!originsInProgress.add(key)) return Set.of(OTHER);
        final Set<String> out = new HashSet<>();
        for (Call call : calls) {
            if (!call.callee().equals(f.name())) continue;
            if (k >= call.args().size()) {
                out.add(OTHER);
                continue;
            }
            final GLSLParser.Assignment_expressionContext arg = call.args().get(k);
            if (arg.getStart() != arg.getStop() || arg.getStart().getType() != GLSLLexer.IDENTIFIER) {
                out.add(OTHER);
                continue;
            }
            final String name = arg.getStart().getText();
            final Function enclosing = call.enclosing();
            final int q = enclosing != null ? enclosing.paramIndex(name) : -1;
            if (q >= 0) {
                if (isSamplerType(enclosing.params().get(q).type())) out.addAll(origins(enclosing, q));
                else out.add(OTHER);
            } else {
                out.add(aliasBySampler.containsKey(name) ? name : OTHER);
            }
        }
        originsInProgress.remove(key);
        originsMemo.put(key, out);
        return out;
    }

    private @Nullable Function functionOf(GLSLParser.Function_definitionContext def) {
        for (Function f : functionList) {
            if (f.def() == def) return f;
        }
        return null;
    }

    private @Nullable Function enclosingFunction(int at) {
        for (Function f : functionList) {
            if (at >= f.start() && at <= f.stop()) return f;
        }
        return null;
    }

    private static boolean isSamplerType(String type) {
        return type.startsWith("sampler") || type.startsWith("isampler") || type.startsWith("usampler");
    }

    private void rewriteImageDeclaration(Alias alias, List<Edit> edits) {
        for (GLSLParser.DeclarationContext decl : index.globalDeclarations()) {
            final GLSLParser.Init_declarator_listContext list = decl.init_declarator_list();
            if (list == null || list.single_declaration() == null || list.single_declaration().typeless_declaration() == null) continue;
            final GLSLParser.Typeless_declarationContext td = list.single_declaration().typeless_declaration();
            if (td.IDENTIFIER() == null || !alias.image().equals(td.IDENTIFIER().getText())) continue;
            final GLSLParser.Type_qualifierContext tq = list.single_declaration().fully_specified_type().type_qualifier();
            GLSLParser.Layout_qualifierContext layout = null;
            for (GLSLParser.Single_type_qualifierContext q : tq.single_type_qualifier()) {
                if (q.storage_qualifier() != null && q.storage_qualifier().WRITEONLY() != null) {
                    edits.add(new Edit(startIdx(q), stopIdx(q), ""));
                } else if (q.layout_qualifier() != null) {
                    layout = q.layout_qualifier();
                }
            }
            if (StorageImageReads.formatQualifier(tq) != null) return;
            if (layout != null) {
                final int at = startIdx(layout.layout_qualifier_id_list());
                edits.add(new Edit(at, at - 1, alias.format() + ", "));
            } else {
                final int at = startIdx(decl);
                edits.add(new Edit(at, at - 1, "layout(" + alias.format() + ") "));
            }
            return;
        }
    }

    private @Nullable String resolveSampler(Call call, int k, @Nullable Map<Integer, String> binding) {
        final GLSLParser.Assignment_expressionContext arg = call.args().get(k);
        if (arg.getStart() != arg.getStop() || arg.getStart().getType() != GLSLLexer.IDENTIFIER) return null;
        final String name = arg.getStart().getText();
        final Function enclosing = call.enclosing();
        final int q = enclosing != null ? enclosing.paramIndex(name) : -1;
        if (q >= 0) return binding != null ? binding.get(q) : null;
        return aliasBySampler.containsKey(name) ? name : null;
    }

    private void addCallEdits(Call call, @Nullable Map<Integer, String> binding, List<Edit> out) {
        final List<GLSLParser.Assignment_expressionContext> args = call.args();
        if (args.isEmpty()) return;
        final ParserRuleContext callee = (ParserRuleContext) call.ctx().getChild(0);
        switch (call.callee()) {
            case "texelFetch", "textureSize" -> {
                final String sampler = resolveSampler(call, 0, binding);
                if (sampler == null) return;
                out.add(new Edit(startIdx(callee), stopIdx(callee), call.callee().equals("texelFetch") ? "imageLoad" : "imageSize"));
                out.add(new Edit(startIdx(args.get(0)), stopIdx(args.get(0)), aliasBySampler.get(sampler).image()));
                final int last = args.size() - 1;
                out.add(new Edit(stopIdx(args.get(last - 1)) + 1, stopIdx(args.get(last)), ""));
            }
            default -> {
                final Function g = functions.get(call.callee());
                if (g == null) return;
                final TreeMap<Integer, String> calleeBinding = new TreeMap<>();
                for (int k = 0; k < args.size() && k < g.params().size(); k++) {
                    if (!isSamplerType(g.params().get(k).type())) continue;
                    final String sampler = resolveSampler(call, k, binding);
                    if (sampler != null) calleeBinding.put(k, sampler);
                }
                if (calleeBinding.isEmpty()) return;
                out.add(new Edit(startIdx(callee), stopIdx(callee), cloneFor(g, calleeBinding).name()));
                removeListItems(args, calleeBinding, out);
            }
        }
    }

    private static void removeListItems(List<? extends ParserRuleContext> items, Map<Integer, String> removed, List<Edit> out) {
        int firstKept = 0;
        while (firstKept < items.size() && removed.containsKey(firstKept)) firstKept++;
        if (firstKept == items.size()) {
            out.add(new Edit(startIdx(items.get(0)), stopIdx(items.get(items.size() - 1)), ""));
            return;
        }
        if (firstKept > 0) out.add(new Edit(startIdx(items.get(0)), startIdx(items.get(firstKept)) - 1, ""));
        for (int k = firstKept + 1; k < items.size(); k++) {
            if (removed.containsKey(k)) out.add(new Edit(stopIdx(items.get(k - 1)) + 1, stopIdx(items.get(k)), ""));
        }
    }

    private Clone cloneFor(Function g, TreeMap<Integer, String> binding) {
        final String key = g.name() + binding;
        final Clone existing = clones.get(key);
        if (existing != null) return existing;
        int n = clones.size();
        String name = g.name() + CLONE_INFIX + n;
        while (!index.occurrences(name).isEmpty() || functions.containsKey(name)) name = g.name() + CLONE_INFIX + ++n;
        final Clone clone = new Clone(g, binding, name);
        clones.put(key, clone);
        pendingClones.add(clone);
        return clone;
    }

    private String cloneText(Clone clone) {
        final Function f = clone.function();
        final List<Edit> local = new ArrayList<>();
        final GLSLParser.Function_prototypeContext proto = f.def().function_prototype();
        local.add(new Edit(proto.IDENTIFIER().getSymbol().getStartIndex(), proto.IDENTIFIER().getSymbol().getStopIndex(), clone.name()));
        final List<GLSLParser.Parameter_declarationContext> params = proto.function_parameters().parameter_declaration();
        removeListItems(params, clone.binding(), local);
        for (Call call : calls) {
            if (call.enclosing() == f) addCallEdits(call, clone.binding(), local);
        }
        final List<Edit> shifted = new ArrayList<>(local.size());
        for (Edit e : local) shifted.add(new Edit(e.startIdx() - f.start(), e.stopIdx() - f.start(), e.replacement()));
        return applyEdits(source.substring(f.start(), f.stop() + 1), shifted);
    }
}
