package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_BLEND;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_COLOR_MASK;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_FRAMEBUFFER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_LOGIC_OP;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_RASTER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_STENCIL;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_VERTEX_INPUT;

public final class FirstDraws {

    public static final int THIS_FRAME = -1;

    private static final int KEPT_FRAMES = 10;
    private static final int PRINTED = 8;
    private static final long COMPUTE_STATE = 1L;
    private static final long KEY_FACTOR = 0x9E3779B97F4A7C15L;

    private record First(int frame, String program, String what, @Nullable DrawState state, int fixed, boolean replayable) {}

    private static final class Seen {
        final LongOpenHashSet states = new LongOpenHashSet();
        final IntOpenHashSet modes = new IntOpenHashSet();
        final IntOpenHashSet blends = new IntOpenHashSet();
        final IntOpenHashSet masks = new IntOpenHashSet();
        final IntOpenHashSet targets = new IntOpenHashSet();
        final IntOpenHashSet layouts = new IntOpenHashSet();
        final IntOpenHashSet fixed = new IntOpenHashSet();
    }

    private final Int2ObjectOpenHashMap<Seen> seenByProgram = new Int2ObjectOpenHashMap<>();
    private final ArrayDeque<First> recent = new ArrayDeque<>();
    private final Set<DrawState> used = new LinkedHashSet<>();
    private Set<DrawState> drawnAtLoad = Set.of();
    private Set<DrawState> saved = Set.of();
    private boolean unsaved;
    private boolean reordered;
    private int frame;

    private boolean primed;
    private int blendGen;
    private int maskGen;
    private int targetGen;
    private int layoutGen;
    private int fixedGens;
    private int clipPlanes;
    private int mode;
    private int blend;
    private int mask;
    private int targets;
    private int layout;
    private int fixed;
    private int lastProgram;
    private long lastKey;

    public void nextFrame() {
        frame++;
        while (!recent.isEmpty() && frame - recent.peekFirst().frame > KEPT_FRAMES) recent.removeFirst();
    }

    public void drawnAtLoad(List<DrawState> states, List<DrawState> learned) {
        drawnAtLoad = new HashSet<>(states);
        saved = new HashSet<>(learned);
        used.clear();
        unsaved = false;
        reordered = false;
    }

    /**
     * The states used since the pack loaded if one of them is not saved yet, or at the {@code end} if any was used. The first one used comes last, the place that is
     * drawn first and dropped last: it is the one a player meets on joining a world.
     */
    public List<DrawState> takeUnsaved(boolean end) {
        if (!unsaved && !(end && reordered)) return List.of();
        unsaved = false;
        reordered = false;
        final List<DrawState> states = new ObjectArrayList<>(used);
        Collections.reverse(states);
        return states;
    }

    public void forget(int program) {
        seenByProgram.remove(program);
        if (program == lastProgram) lastProgram = 0;
    }

    public void note(GLContextState glCtx, int mode) {
        final int program = glCtx.effectiveProgram;
        final int[] gens = glCtx.generations;
        final boolean targetMoved = !primed || gens[GEN_FRAMEBUFFER] != targetGen;
        final boolean blendMoved = targetMoved || gens[GEN_BLEND] != blendGen;
        final boolean maskMoved = targetMoved || gens[GEN_COLOR_MASK] != maskGen;
        final boolean layoutMoved = !primed || gens[GEN_VERTEX_INPUT] != layoutGen;
        // Generations only grow, so their sum moves whenever one of them does.
        final int nowFixedGens = gens[GEN_DEPTH] + gens[GEN_RASTER] + gens[GEN_STENCIL] + gens[GEN_LOGIC_OP];
        final boolean fixedMoved = targetMoved || nowFixedGens != fixedGens || glCtx.clipPlaneEnabledMask != clipPlanes;
        if (program == lastProgram && mode == this.mode && !blendMoved && !maskMoved && !layoutMoved && !fixedMoved) return;
        primed = true;
        this.mode = mode;
        if (targetMoved) {
            targetGen = gens[GEN_FRAMEBUFFER];
            targets = targetKey(glCtx);
        }
        if (blendMoved) {
            blendGen = gens[GEN_BLEND];
            blend = blendKey(glCtx);
        }
        if (maskMoved) {
            maskGen = gens[GEN_COLOR_MASK];
            mask = maskKey(glCtx);
        }
        if (layoutMoved) {
            layoutGen = gens[GEN_VERTEX_INPUT];
            layout = glCtx.vaos.layoutKey();
        }
        if (fixedMoved) {
            fixedGens = nowFixedGens;
            clipPlanes = glCtx.clipPlaneEnabledMask;
            fixed = FixedStateBits.of(glCtx);
        }
        if (program == 0) return;
        final long key = ((((mode * KEY_FACTOR + blend) * KEY_FACTOR + mask) * KEY_FACTOR + targets) * KEY_FACTOR + layout) * KEY_FACTOR + fixed;
        if (program == lastProgram && key == lastKey) return;
        lastProgram = program;
        lastKey = key;
        final Seen seen = seen(program);
        if (seen.states.add(key)) add(glCtx, seen);
    }

    public void noteDispatch(int program) {
        if (program != 0 && seen(program).states.add(COMPUTE_STATE)) remember(SlowFrameLog.describeProgram(program, false), "first dispatch", null, 0, false);
    }

    private void remember(String program, String what, @Nullable DrawState state, int fixed, boolean replayable) {
        recent.addLast(new First(frame, program, what, state, fixed, replayable));
    }

    private Seen seen(int program) {
        Seen seen = seenByProgram.get(program);
        if (seen == null) {
            seen = new Seen();
            seenByProgram.put(program, seen);
        }
        return seen;
    }

    private void add(GLContextState glCtx, Seen seen) {
        final boolean first = seen.modes.isEmpty();
        final StringBuilder changed = new StringBuilder();
        if (seen.modes.add(mode)) changed.append(", new primitive mode");
        if (seen.blends.add(blend)) changed.append(", new blend");
        if (seen.masks.add(mask)) changed.append(", new color mask");
        if (seen.targets.add(targets)) changed.append(", new targets");
        if (seen.layouts.add(layout)) changed.append(", new vertex layout");
        if (seen.fixed.add(fixed)) changed.append(", new fixed state");
        final String what = first ? "first draw" : changed.length() == 0 ? "new combination" : changed.substring(2);
        final int program = glCtx.effectiveProgram;
        final boolean fixedFunction = glCtx.effectiveProgramFfp;
        final DrawState state = DrawState.of(glCtx, mode, SlowFrameLog.describeProgram(program, fixedFunction));
        final boolean replayable = !fixedFunction && SlowFrameLog.isNamed(program) && state.isDrawable();
        if (replayable && used.add(state)) {
            reordered = true;
            if (!saved.contains(state)) unsaved = true;
        }
        remember(state.program(), drawnAtLoad.contains(state) ? what + ", drawn at load" : what, state, fixed, replayable);
    }

    private static int oldest(int renderAhead) {
        return renderAhead == THIS_FRAME ? 0 : renderAhead > 0 ? renderAhead : KEPT_FRAMES;
    }

    /** A render-ahead fence wait is stuck on a draw {@code renderAhead} frames old. Without a limit the age is unknown. */
    public void append(StringBuilder line, int renderAhead) {
        final int oldest = oldest(renderAhead);
        int found = 0;
        final Set<String> more = new LinkedHashSet<>();
        for (First first : recent) {
            final int age = frame - first.frame;
            if (age > oldest) continue;
            if (++found > PRINTED) {
                more.add(first.program + " (" + first.what + ')');
                continue;
            }
            if (found > 1) {
                line.append("; ");
            } else {
                line.append(renderAhead == THIS_FRAME ? " | new draw states in this frame: " : " | new draw states (render-ahead " + renderAhead + "): ");
            }
            if (renderAhead != THIS_FRAME) line.append(age).append(" frames ago ");
            line.append(first.program).append(" (").append(first.what);
            if (first.state != null) line.append("; ").append(first.state.text()).append("; ").append(FixedStateBits.text(first.fixed));
            line.append(')');
        }
        for (String text : more) line.append("; ").append(text);
        if (found == 0) {
            line.append(" | no new draw states in ").append(renderAhead == THIS_FRAME ? "this frame" : "the last " + (oldest + 1) + " frames");
        }
    }

    public List<DrawState> replayable(int renderAhead) {
        final int oldest = oldest(renderAhead);
        final List<DrawState> states = new ObjectArrayList<>();
        for (First first : recent) {
            if (first.replayable && frame - first.frame <= oldest) states.add(first.state);
        }
        return states;
    }

    static int targetFormat(int[] textures, int drawBuffer) {
        final int slot = drawBuffer - GL30.GL_COLOR_ATTACHMENT0;
        if (textures == null || slot < 0 || slot >= 16 || textures[slot] == 0) return DrawState.UNKNOWN_FORMAT;
        return TextureInfoCache.INSTANCE.getInfo(textures[slot]).getInternalFormat();
    }

    static int depthFormat(int[] textures) {
        final int texture = textures == null ? 0 : textures[GLSMTextureLifetime.DEPTH_SLOT];
        return texture == 0 ? 0 : TextureInfoCache.INSTANCE.getInfo(texture).getInternalFormat();
    }

    private static int targetKey(GLContextState glCtx) {
        final int[] drawBuffers = glCtx.drawBuffer.current().drawBuffers;
        if (glCtx.drawFramebuffer == 0) return drawBuffers[0] == GL11.GL_NONE ? 0 : 1;
        final int[] textures = glCtx.framebufferTextures.get(glCtx.drawFramebuffer);
        int key = 31 + depthFormat(textures);
        for (int drawBuffer : drawBuffers) key = key * 31 + (drawBuffer == GL11.GL_NONE ? 0 : targetFormat(textures, drawBuffer));
        return key;
    }

    private static int blendKey(GLContextState glCtx, int buffer) {
        if (!GLSMEnable.isIndexedEnabled(glCtx, GL11.GL_BLEND, buffer)) return 0;
        int key = 1;
        for (int field = 0; field < GLSMBlend.FUNC_FIELDS; field++) key = key * 31 + GLSMBlend.bufferBlendFunc(glCtx, buffer, field);
        return (key * 31 + GLSMBlend.bufferBlendEquation(glCtx, buffer, false)) * 31 + GLSMBlend.bufferBlendEquation(glCtx, buffer, true);
    }

    private static int blendKey(GLContextState glCtx) {
        return usedBuffersKey(glCtx, true, glCtx.bufferBlendEnables.isSplit() || glCtx.bufferBlendFuncs.isSplit() || glCtx.bufferBlendEquations.isSplit());
    }

    private static int maskKey(GLContextState glCtx) {
        return usedBuffersKey(glCtx, false, glCtx.bufferColorMasks.isSplit());
    }

    private static int usedBuffersKey(GLContextState glCtx, boolean blend, boolean split) {
        final int[] drawBuffers = glCtx.drawBuffer.current().drawBuffers;
        boolean any = false;
        boolean same = true;
        int first = 0;
        int all = 1;
        for (int i = 0; i < drawBuffers.length; i++) {
            if (drawBuffers[i] == GL11.GL_NONE) continue;
            final int key = blend ? blendKey(glCtx, i) : GLSMBlend.bufferColorMask(glCtx, i);
            if (!any) first = key;
            if (!split) return first;
            any = true;
            same &= key == first;
            all = all * 31 + key;
        }
        return same ? first : all;
    }
}
