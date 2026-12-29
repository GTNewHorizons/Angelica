package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DrawState.Attribute;
import com.gtnewhorizons.angelica.glsm.DrawState.Blend;
import com.gtnewhorizons.angelica.glsm.DrawState.Target;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;

import java.util.List;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A draw state without its targets, in the words of {@link DrawState#text}. */
public record DrawShape(String program, int mode, @Nullable Blend blend, int mask, List<Attribute> attributes) {

    private static final Pattern LINE = Pattern.compile("([^;]+); ([A-Z_]+); blend (?:off|([A-Z_]+) ([A-Z_]+) ([A-Z_]+) ([A-Z_]+)); mask (none|(?=[rgba])r?g?b?a?); vertex((?: .+)?)");
    private static final Pattern ATTRIBUTE = Pattern.compile(" (\\d{1,2}):(\\d)x([A-Z_]+)@(\\d{1,6})/(\\d{1,6})( normalized)?( integer)?( instanced)?(?: buffer (\\d{1,2}))?(?= |$)");
    private static final int UNKNOWN = -1;

    public static @Nullable DrawShape parse(String text) {
        final Matcher line = LINE.matcher(text);
        if (!line.matches()) return null;
        final int mode = named(line.group(2), GLDebug::getPrimitiveModeName, GL11.GL_POINTS, GL40.GL_PATCHES);
        Blend blend = null;
        if (line.group(3) != null) {
            blend = new Blend(factor(line.group(3)), factor(line.group(4)), factor(line.group(5)), factor(line.group(6)), GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            if (!GLSMBlend.areBlendFactors(blend.srcRgb(), blend.dstRgb(), blend.srcAlpha(), blend.dstAlpha())) return null;
        }
        final List<Attribute> attributes = attributes(line.group(8));
        return mode == UNKNOWN || attributes == null ? null : new DrawShape(line.group(1), mode, blend, mask(line.group(7)), attributes);
    }

    private static @Nullable List<Attribute> attributes(String text) {
        final List<Attribute> attributes = new ObjectArrayList<>();
        final Matcher in = ATTRIBUTE.matcher(text);
        int end = 0;
        while (end < text.length()) {
            if (!in.find(end) || in.start() != end) return null;
            end = in.end();
            final int type = named(in.group(3), GLTypes::name, GL11.GL_BYTE, GL30.GL_HALF_FLOAT);
            if (type == UNKNOWN) return null;
            attributes.add(new Attribute(Integer.parseInt(in.group(1)), Integer.parseInt(in.group(2)), type, in.group(6) != null, in.group(7) != null, in.group(8) != null ? 1 : 0,
                Integer.parseInt(in.group(5)), in.group(9) != null ? Integer.parseInt(in.group(9)) : 0, Integer.parseInt(in.group(4))));
        }
        return attributes;
    }

    private static int mask(String text) {
        if (text.equals("none")) return 0;
        return (text.indexOf('r') >= 0 ? GLSMBlend.MASK_RED : 0) | (text.indexOf('g') >= 0 ? GLSMBlend.MASK_GREEN : 0)
            | (text.indexOf('b') >= 0 ? GLSMBlend.MASK_BLUE : 0) | (text.indexOf('a') >= 0 ? GLSMBlend.MASK_ALPHA : 0);
    }

    private static int factor(String name) {
        int factor = named(name, GLDebug::getBlendFactorName, GL11.GL_ZERO, GL11.GL_ONE);
        if (factor == UNKNOWN) factor = named(name, GLDebug::getBlendFactorName, GL11.GL_SRC_COLOR, GL11.GL_SRC_ALPHA_SATURATE);
        return factor != UNKNOWN ? factor : named(name, GLDebug::getBlendFactorName, GL11.GL_CONSTANT_COLOR, GL11.GL_ONE_MINUS_CONSTANT_ALPHA);
    }

    private static int named(String name, IntFunction<String> nameOf, int first, int last) {
        for (int value = first; value <= last; value++) {
            if (nameOf.apply(value).equals(name)) return value;
        }
        return UNKNOWN;
    }

    /** Null if {@link DrawState#draw} has no way to make such targets. */
    public @Nullable DrawState on(int[] colorFormats, int depthFormat) {
        final List<Target> targets = new ObjectArrayList<>();
        for (int i = 0; i < colorFormats.length; i++) targets.add(new Target(i, colorFormats[i], mask, blend));
        final DrawState state = new DrawState(program, mode, false, targets, depthFormat, attributes);
        return state.isDrawable() ? state : null;
    }
}
