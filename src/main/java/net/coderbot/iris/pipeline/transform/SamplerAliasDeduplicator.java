package net.coderbot.iris.pipeline.transform;

import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.List;
import java.util.Map;

final class SamplerAliasDeduplicator {

    private static final List<List<String>> GROUPS = List.of(
        List.of("tex", "texture", "gtexture"),
        List.of("depthtex0", "gdepthtex"),
        List.of("dhDepthTex0", "dhDepthTex")
    );

    private SamplerAliasDeduplicator() {}

    static void transformGrouped(Map<PatchShaderType, Transformer> trees, Parameters parameters) {
        for (List<String> names : GROUPS) {
            applyGroup(trees, names);
        }
    }

    private static void applyGroup(Map<PatchShaderType, Transformer> trees, List<String> names) {
        final String canonical = names.get(0);
        for (Transformer t : trees.values()) {
            if (t == null) continue;
            for (String alias : names.subList(1, names.size())) {
                final var declarator = GlslAstHelpers.topLevelDeclarator(t, alias);
                if (declarator == null) continue;
                GlslAstHelpers.renameLocals(t, names);
                if (t.findType(canonical) == t.findType(alias)) GlslAstHelpers.removeDeclarator(t, declarator);
                else if (t.hasVariable(canonical)) continue;
                t.rename(alias, canonical);
            }
        }
    }
}
