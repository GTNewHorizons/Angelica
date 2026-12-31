package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderingScope;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

final class Contexts {

    private static final class ContextUse {
        final GLContextState context;
        final boolean shared;
        final Object drawable;
        @Nullable Thread thread;
        @Nullable Recorder recorder;
        @Nullable Recorder ended;
        long released;
        boolean counted;
        boolean enteredBefore;
        volatile boolean undefinedAfterPresent;
        boolean undrawnSincePresent = true;
        @Nullable ImageVersion shown;
        @Nullable Fbo0Target target;
        volatile @Nullable RenderTargets targets;
        volatile @Nullable RenderTargets moved;

        ContextUse(GLContextState context, boolean shared, Object drawable) {
            this.context = context;
            this.shared = shared;
            this.drawable = drawable;
        }
    }

    private final VulkanSession session;
    private volatile ContextUse[] contexts = {};
    private final ThreadLocal<ContextUse> current = new ThreadLocal<>();
    private int neverEntered;
    private int width = 1;
    private int height = 1;

    Contexts(VulkanSession session) {
        this.session = session;
    }

    void start() {
        final GLContextState c = GLStateManager.ctx();
        width = Math.max(1, (int) IssuedState.viewport(c, 0, 2));
        height = Math.max(1, (int) IssuedState.viewport(c, 0, 3));
        enter(c, false, "The display context");
    }

    void makeCurrent(Object drawable) {
        final GLContextState c = GLStateManager.ctx();
        enter(c, c != GLStateManager.primaryContext(), drawable);
    }

    void enter(GLContextState c, boolean shared, Object drawable) {
        final ContextUse previous = current.get();
        if (previous != null && previous.context == c) return;
        final ContextUse next = claim(c, shared, drawable);
        boolean entered = false;
        try {
            if (previous != null) leave(previous);
            if (countsNow(next)) session.recorders.sharedContextCreated();
            final RecorderState r = session.recorder();
            r.recorder.follow(next.released);
            if (next.ended != null) {
                r.recorder.followEnded(next.ended);
                session.queries.threadDied(c);
            }
            next.recorder = r.recorder;
            r.textureUploads.pixelStore.forget();
            r.tracker.forget();
            r.currentProgram = session.programs.contextEntered(c);
            next.ended = null;
            entered = true;
        } finally {
            if (!entered) unclaim(next);
        }
        current.set(next);
    }

    private synchronized void unclaim(ContextUse h) {
        h.recorder = null;
        h.thread = null;
    }

    private synchronized ContextUse claim(GLContextState c, boolean shared, Object drawable) {
        ContextUse h = find(c);
        if (h == null) {
            h = new ContextUse(c, shared, drawable);
            final ContextUse[] all = Arrays.copyOf(contexts, contexts.length + 1);
            all[all.length - 1] = h;
            contexts = all;
        }
        final Thread me = Thread.currentThread();
        if (h.thread != null) {
            if (isLive(h)) {
                throw new IllegalStateException(drawable + " is current on thread '" + h.thread.getName() + "', thread '" + me.getName() + "' cannot have it as well");
            }
            if (h.recorder != null) h.ended = h.recorder;
        }
        h.thread = me;
        return h;
    }

    private void leave(ContextUse h) {
        session.queries.contextLeaving(h.context);
        final long point = session.recorders.flush(session.recorder().recorder, "context release");
        synchronized (this) {
            h.released = point;
            h.recorder = null;
            h.thread = null;
        }
        current.remove();
    }

    void release(Object drawable) {
        final ContextUse h = current.get();
        if (h != null && isOtherShared(h, drawable)) return;
        if (h != null) leave(h);
        session.releaseRecorder();
    }

    private synchronized boolean isOtherShared(ContextUse own, Object drawable) {
        final ContextUse named = of(drawable);
        if (named != null) return named != own && named.shared;
        return !(drawable instanceof Thread) && !isDisplay(drawable);
    }

    private @Nullable ContextUse of(Object drawable) {
        for (ContextUse h : contexts) {
            if (h.drawable == drawable) return h;
        }
        return null;
    }

    private static boolean isLive(ContextUse h) {
        return h.thread != null && h.thread.isAlive();
    }

    private boolean isDisplay(Object drawable) {
        return session.frames.gameWindow == null || drawable == session.frames.gameWindow.drawable();
    }

    boolean isCurrent() {
        return current.get() != null;
    }

    boolean isCurrent(Object drawable) {
        final ContextUse own = current.get();
        if (own == null) return false;
        final ContextUse named = of(drawable);
        return named != null ? named == own : !own.shared && isDisplay(drawable);
    }

    boolean isDisplayCurrent() {
        final ContextUse h = current.get();
        return h != null && !h.shared;
    }

    @Nullable ImageVersion drawnToWindow() {
        final ContextUse h = current.get();
        if (h == null || h.shared || h.undefinedAfterPresent) return null;
        if (h.shown != null) return h.shown;
        if (h.undrawnSincePresent) return null;
        final RenderTargets targets = h.targets;
        return targets == null ? null : Framebuffers.image(targets.color(0));
    }

    boolean show(ImageVersion image) {
        final ContextUse h = current.get();
        if (h == null || h.shared) return false;
        if (h.undefinedAfterPresent) reuse(h);
        final ImageVersion color = Framebuffers.image(targets(h).color(0));
        if (image.width() != color.width() || image.height() != color.height() || image.format().vkFormat() != color.format().vkFormat()) return false;
        if (!VersionUses.pin(image)) return false;
        forgetShown(h);
        h.shown = image;
        return true;
    }

    private static void forgetShown(ContextUse h) {
        if (h.shown != null) VersionUses.unpin(h.shown);
        h.shown = null;
    }

    void presented(RenderingScope scope) {
        final ContextUse h = current.get();
        if (h.targets != null) scope.forgetClears(h.targets);
        forgetShown(h);
        h.undefinedAfterPresent = true;
    }

    void notPresented(ImageVersion image) {
        final ContextUse h = current.get();
        h.undefinedAfterPresent = false;
        if (h.targets != null && Framebuffers.image(h.targets.color(0)) == image) return;
        if (!VersionUses.pin(image)) return;
        forgetShown(h);
        h.shown = image;
    }

    void keepShown() {
        final ContextUse h = current.get();
        if (h != null && h.shown != null) use(h);
    }

    private void use(ContextUse h) {
        if (h.undefinedAfterPresent) reuse(h);
        final ImageVersion shown = h.shown;
        if (shown == null) return;
        h.undrawnSincePresent = false;
        final RecorderState r = session.recorder();
        r.recorder.uses().readReplaced(shown);
        r.blits.images.copy(shown, Framebuffers.image(targets(h).color(0)));
        forgetShown(h);
    }

    private synchronized void reuse(ContextUse h) {
        final int windowWidth = session.frames.gameWindow.width();
        final int windowHeight = session.frames.gameWindow.height();
        if (windowWidth > 0 && windowHeight > 0 && (windowWidth != width || windowHeight != height)) {
            width = windowWidth;
            height = windowHeight;
            retireTarget(h);
        }
        h.undefinedAfterPresent = false;
        h.undrawnSincePresent = true;
    }

    void sharedCreated() {
        synchronized (this) {
            neverEntered++;
        }
        session.recorders.sharedContextCreated();
    }

    private synchronized boolean countsNow(ContextUse h) {
        if (!h.shared || h.counted) return false;
        h.counted = true;
        final boolean returns = h.enteredBefore;
        h.enteredBefore = true;
        if (returns || neverEntered == 0) return true;
        neverEntered--;
        return false;
    }

    synchronized void retireShared() {
        for (ContextUse h : contexts) {
            if (!h.counted || isLive(h)) continue;
            h.counted = false;
            session.recorders.sharedContextDestroyed();
            retireTarget(h);
            session.programs.contextRetired(h.context);
            session.vertexArrays.retired(h.context);
        }
    }

    RenderTargets defaultTarget(GLContextState c) {
        final RenderTargets targets = defaultSource(c);
        known(c).undrawnSincePresent = false;
        return targets;
    }

    RenderTargets defaultSource(GLContextState c) {
        final ContextUse h = known(c);
        use(h);
        return targets(h);
    }

    RenderTargets defaultDepthStencil(GLContextState c) {
        final ContextUse h = known(c);
        if (h.undefinedAfterPresent) reuse(h);
        return targets(h);
    }

    private RenderTargets targets(ContextUse h) {
        final RenderTargets targets = h.targets;
        return targets != null ? targets : createTargets(h);
    }

    RenderTargets movedTarget(GLContextState c, int slot) {
        final ContextUse h = known(c);
        use(h);
        h.undrawnSincePresent = false;
        final RenderTargets moved = h.moved;
        return moved != null && moved.formats.colorCount() == slot + 1 ? moved : move(h, slot);
    }

    private synchronized RenderTargets move(ContextUse h, int slot) {
        final RenderTargets whole = createTargets(h);
        final Attachment[] colors = new Attachment[slot + 1];
        if (slot >= 0) colors[slot] = whole.color(0);
        return h.moved = new RenderTargets(colors, whole.depth, whole.stencil, whole.width, whole.height, true);
    }

    synchronized Fbo0Target fbo0(GLContextState c) {
        final ContextUse h = known(c);
        if (h.target == null) createTargets(h);
        return h.target;
    }

    private synchronized RenderTargets createTargets(ContextUse h) {
        if (h.targets != null) return h.targets;
        final Fbo0Target target = Fbo0Target.create(session.images, session.formats, session.recorders, width, height);
        final RenderTargets targets;
        try {
            final Attachment depthStencil = attachment(target.depthStencil(), target.depthStencilView());
            targets = new RenderTargets(new Attachment[] {attachment(target.color(), target.colorView())}, depthStencil, depthStencil, target.width(), target.height(), true);
        } catch (Throwable t) {
            target.color().destroy();
            target.depthStencil().destroy();
            throw t;
        }
        h.target = target;
        return h.targets = targets;
    }

    private static Attachment attachment(ImageVersion image, long view) {
        return new Attachment(image.image(), image, SubresourceRange.level(image.image(), 0), 0, view, image.format().vkFormat());
    }

    private void retireTarget(ContextUse h) {
        forgetShown(h);
        if (h.target == null) return;
        h.target.retire();
        h.target = null;
        h.targets = null;
        h.moved = null;
    }

    private ContextUse known(GLContextState c) {
        final ContextUse h = find(c);
        if (h == null) throw new IllegalStateException("the context was never made current");
        return h;
    }

    private @Nullable ContextUse find(GLContextState c) {
        for (ContextUse h : contexts) {
            if (h.context == c) return h;
        }
        return null;
    }

    synchronized void destroy() {
        for (ContextUse h : contexts) {
            retireTarget(h);
        }
        contexts = new ContextUse[0];
    }
}
