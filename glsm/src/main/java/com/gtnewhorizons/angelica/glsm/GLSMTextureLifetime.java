package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongMaps;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_FRAMEBUFFER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.acquireDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.drawableContextStates;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.primaryContext;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.releaseDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.splashComplete;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMTextureLifetime {

    private GLSMTextureLifetime() {}

    // Deferred texture deletion: names kept valid until glGenTextures recycles them.
    // Emulates Mesa/compat-profile behavior where delete-then-bind doesn't error.
    private static final Int2LongOpenHashMap deferredDeleteTextures = new Int2LongOpenHashMap();
    private static final long DEFERRED_ABSENT = Long.MIN_VALUE;
    private static final long DEFERRED_ATTACHED = -1;
    private static final long DEFERRED_RELEASED = -2;
    private static final int RELEASE_DELAY_FRAMES = 3;
    private static long frameIndex;
    private static long nextReleaseFrame = Long.MAX_VALUE;
    private static final IntArrayList capturedDeletes = new IntArrayList();
    private static Thread capturingThread;
    private static final Int2IntOpenHashMap textureTargets = new Int2IntOpenHashMap();
    // Only names GLSM generated reject a second target: raw GL may have recycled any other.
    private static final int ISSUED = 1 << 30;
    private static final int MAX_INDEXED_NAME = 1 << 22;
    // Read without the draw lock: a race during splash can only miss.
    private static byte[] establishedSlots = new byte[1024];
    private static final Int2IntOpenHashMap textureFramebufferRefs = new Int2IntOpenHashMap();
    private static final FloatBuffer TRANSPARENT_BLACK = BufferUtils.createFloatBuffer(4);
    private static final Tracy.ZoneId Z_TEX_RELEASE_STORAGE = Tracy.zoneId("texReleaseStorage", Tracy.COLOR_FFP);
    private static final Tracy.ZoneId Z_TEX_RESCUE_RESET = Tracy.zoneId("texRescueReset", Tracy.COLOR_FFP);
    private static final Tracy.ZoneId Z_TEX_FLUSH_DELETES = Tracy.zoneId("texFlushDeletes", Tracy.COLOR_FFP);
    static {
        deferredDeleteTextures.defaultReturnValue(DEFERRED_ABSENT);
    }

    /**
     * Defer deleting textures until it has been reclaimed.
     * Why you might ask?  In compat profile if you bind a texture that doesn't exist, ie a deleted texture,
     * mesa will silently create it for you, in core this is an error.  Why would you be binding a deleted texture?
     * Damned if I know, but vanilla and mods do it... they create one, delete it, and then bind it....
     * */
    static void deferDeleteTexture(int id) {
        final GLContextState glCtx = ctx();
        if (id == 0) return;

        final int savedUnit = glCtx.activeTextureUnit.getValue();
        int activeUnit = savedUnit;

        // Unbind from all units that have this texture
        for (int i = 0; i <= glCtx.maxBoundTextureUnit; i++) {
            final TextureBindingStack unitBindings = glCtx.textures.getTextureUnitBindings(i);
            final int last = unitBindings.lastTargetIndex();
            boolean unboundBesideLast = false;
            for (int t = 0; t < TextureTargets.TARGET_COUNT; t++) {
                if (unitBindings.getBindingAt(t) != id) continue;
                if (i != activeUnit) {
                    GLSMTextures.setActiveTextureInternal(glCtx, i);
                    activeUnit = i;
                }
                RENDER_BACKEND.bindTexture(TextureTargets.target(t), 0);
                if (t != last && t != TextureTargets.TEXTURE_BUFFER) unboundBesideLast = true;
            }
            final int lastBinding = unitBindings.getBindingAt(last);
            if (unboundBesideLast && lastBinding != id && lastBinding != 0) RENDER_BACKEND.bindTexture(TextureTargets.target(last), lastBinding);
        }

        for (int i = 0; i <= glCtx.maxBoundImageUnit; i++) {
            final ImageUnitBinding image = glCtx.imageUnits.get(i);
            if (image != null && image.getTexture() == id) {
                RENDER_BACKEND.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
            }
        }

        if (activeUnit != savedUnit) {
            GLSMTextures.setActiveTextureInternal(glCtx, savedUnit);
        }

        final boolean locked = acquireDrawLock();
        try {
            detachFromFramebuffer(glCtx, GL30.GL_DRAW_FRAMEBUFFER, glCtx.drawFramebuffer, id);
            if (glCtx.readFramebuffer != glCtx.drawFramebuffer) detachFromFramebuffer(glCtx, GL30.GL_READ_FRAMEBUFFER, glCtx.readFramebuffer, id);
            if (textureFramebufferRefs.get(id) > 0) deferredDeleteTextures.put(id, DEFERRED_ATTACHED);
            else scheduleRelease(id);
        } finally {
            if (locked) releaseDrawLock();
        }
        if (Thread.currentThread() == capturingThread) capturedDeletes.add(id);
    }

    /** Only this thread's deletes: the splash thread may still draw with textures others deleted. */
    public static void captureDeletes() {
        capturingThread = Thread.currentThread();
    }

    public static void releaseCapturedDeletes() {
        capturingThread = null;
        final boolean locked = acquireDrawLock();
        try {
            for (int i = 0; i < capturedDeletes.size(); i++) {
                final int id = capturedDeletes.getInt(i);
                if (deferredDeleteTextures.get(id) < 0) continue;
                releaseStorage(id);
                deferredDeleteTextures.put(id, DEFERRED_RELEASED);
            }
        } finally {
            if (locked) releaseDrawLock();
        }
        capturedDeletes.clear();
    }

    private static void scheduleRelease(int id) {
        deferredDeleteTextures.put(id, frameIndex);
        nextReleaseFrame = Math.min(nextReleaseFrame, frameIndex + RELEASE_DELAY_FRAMES);
    }

    static final long BIND_REJECTED = Long.MIN_VALUE + 1;

    // Rebinding a deferred-delete texture rescues it (Mesa/compat-profile behavior)
    static long claimForBind(int texture, int target, int slot) {
        if (texture == 0) return DEFERRED_ABSENT;
        final boolean established = establishedOn(texture, slot);
        if (established && deferredDeleteTextures.isEmpty()) return DEFERRED_ABSENT;
        final boolean locked = acquireDrawLock();
        try {
            final long state = deferredDeleteTextures.isEmpty() ? DEFERRED_ABSENT : deferredDeleteTextures.get(texture);
            if (state == DEFERRED_ABSENT) return established || establishTarget(texture, target) ? DEFERRED_ABSENT : BIND_REJECTED;
            return establishedTarget(texture) == target ? deferredDeleteTextures.remove(texture) : BIND_REJECTED;
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    static void finishRescue(int target, int texture, long claim) {
        if (claim != DEFERRED_ABSENT) resetRescuedTexture(target, texture, claim);
    }

    private static boolean establishTarget(int texture, int target) {
        final int record = textureTargets.get(texture);
        final int established = record & ~ISSUED;
        if (established == target) return true;
        if (established != 0 && (record & ISSUED) != 0) return false;
        textureTargets.put(texture, target | (record & ISSUED));
        if ((record & ISSUED) != 0) indexEstablished(texture, target);
        return true;
    }

    private static boolean establishedOn(int texture, int slot) {
        final byte[] slots = establishedSlots;
        return texture > 0 && texture < slots.length && slots[texture] == slot + 1;
    }

    private static void indexEstablished(int texture, int target) {
        if (texture <= 0 || texture >= MAX_INDEXED_NAME) return;
        byte[] slots = establishedSlots;
        if (texture >= slots.length) {
            if (target == 0) return;
            slots = Arrays.copyOf(slots, Math.min(MAX_INDEXED_NAME, Math.max(texture + 1, slots.length * 2)));
            establishedSlots = slots;
        }
        slots[texture] = (byte) (TextureTargets.index(target) + 1);
    }

    private static int establishedTarget(int texture) {
        final int established = textureTargets.get(texture) & ~ISSUED;
        return established == 0 ? GL11.GL_TEXTURE_2D : established;
    }

    public static int targetOf(int texture) {
        final boolean locked = acquireDrawLock();
        try {
            return establishedTarget(texture);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    static boolean hasPendingDeletes() {
        return !deferredDeleteTextures.isEmpty();
    }

    static boolean isDeferredDelete(int texture) {
        if (texture == 0 || deferredDeleteTextures.isEmpty()) return false;
        final boolean locked = acquireDrawLock();
        try {
            return deferredDeleteTextures.containsKey(texture);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void onFrameEnd() {
        frameIndex++;
        if (!splashComplete || frameIndex < nextReleaseFrame) return;
        nextReleaseFrame = Long.MAX_VALUE;
        for (Int2LongMap.Entry entry : Int2LongMaps.fastIterable(deferredDeleteTextures)) {
            final long since = entry.getLongValue();
            if (since < 0) continue;
            if (frameIndex - since < RELEASE_DELAY_FRAMES) {
                nextReleaseFrame = Math.min(nextReleaseFrame, since + RELEASE_DELAY_FRAMES);
                continue;
            }
            releaseStorage(entry.getIntKey());
            entry.setValue(DEFERRED_RELEASED);
        }
    }

    public static int deferredTexturesAwaitingRelease() {
        int count = 0;
        final LongIterator it = deferredDeleteTextures.values().iterator();
        while (it.hasNext()) {
            if (it.nextLong() != DEFERRED_RELEASED) count++;
        }
        return count;
    }

    private static void releaseStorage(int id) {
        final int target = establishedTarget(id);
        switch (target) {
            case GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL31.GL_TEXTURE_RECTANGLE -> releaseStorageImage(id, target);
            case GL31.GL_TEXTURE_BUFFER -> releaseStorageBuffer(id);
            default -> {}
        }
    }

    private static void releaseStorageImage(int id, int target) {
        if (Tracy.ENABLED) Tracy.beginZone(Z_TEX_RELEASE_STORAGE);
        try {
            final GLContextState glCtx = ctx();
            final TextureBindingStack unit = glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue());
            final int previous = unit.getBinding(target);
            GLSMTextures.bindTextureInternal(glCtx, target, id);
            if (bindTook(target, id)) releaseBoundStorage(target);
            restoreUnitAfterBind(glCtx, unit, id, target, previous);
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    private static void releaseStorageBuffer(int id) {
        if (Tracy.ENABLED) Tracy.beginZone(Z_TEX_RELEASE_STORAGE);
        try {
            final GLContextState glCtx = ctx();
            final int previous = glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue()).getBufferBinding();
            GLSMTextures.bindTextureInternal(glCtx, GL31.GL_TEXTURE_BUFFER, id);
            if (bindTook(GL31.GL_TEXTURE_BUFFER, id)) RENDER_BACKEND.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, 0);
            GLSMTextures.bindTextureInternal(glCtx, GL31.GL_TEXTURE_BUFFER, previous);
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    private static void restoreUnitAfterBind(GLContextState glCtx, TextureBindingStack unit, int deleted, int target, int previous) {
        GLSMTextures.bindTextureInternal(glCtx, target, previous == deleted ? 0 : previous);
        final int last = unit.getTarget();
        if (last == target) return;
        GLSMTextures.bindTextureInternal(glCtx, last, unit.getBinding() == deleted ? 0 : unit.getBinding());
    }

    static void recordTarget(int texture, int target) {
        final boolean locked = acquireDrawLock();
        try {
            textureTargets.put(texture, target | ISSUED);
            indexEstablished(texture, target);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    static void markIssued(int texture) {
        final boolean locked = acquireDrawLock();
        try {
            textureTargets.put(texture, ISSUED);
            indexEstablished(texture, 0);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    private static void releaseBoundStorage(int target) {
        if (RenderSystem.supportsTextureStorage() && RENDER_BACKEND.getTexParameteri(target, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != 0) return;
        int size = Math.max(RENDER_BACKEND.getTexLevelParameteri(target, 0, GL11.GL_TEXTURE_WIDTH), RENDER_BACKEND.getTexLevelParameteri(target, 0, GL11.GL_TEXTURE_HEIGHT));
        if (target == GL12.GL_TEXTURE_3D) size = Math.max(size, RENDER_BACKEND.getTexLevelParameteri(target, 0, GL12.GL_TEXTURE_DEPTH));
        final int levels = target == GL31.GL_TEXTURE_RECTANGLE ? 1 : TextureInfo.defaultMipLevels(size, size);
        GLSMBuffers.suspendPixelUnpackBuffer();
        for (int level = 0; level < levels; level++) {
            switch (target) {
                case GL11.GL_TEXTURE_1D -> RENDER_BACKEND.texImage1D(target, level, GL11.GL_RGBA8, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                case GL12.GL_TEXTURE_3D -> RENDER_BACKEND.texImage3D(target, level, GL11.GL_RGBA8, 0, 0, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                default -> RENDER_BACKEND.texImage2D(target, level, GL11.GL_RGBA8, 0, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            }
        }
        GLSMBuffers.restorePixelUnpackBuffer(null);
    }

    private static boolean bindTook(int target, int texture) {
        return RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target)) == texture;
    }

    private static void resetRescuedTexture(int target, int texture, long state) {
        if (Tracy.ENABLED) Tracy.beginZone(Z_TEX_RESCUE_RESET);
        try {
            if (!bindTook(target, texture)) return;
            if (target == GL11.GL_TEXTURE_2D && state >= 0) releaseBoundStorage(target);
            if (target == GL31.GL_TEXTURE_BUFFER && state >= 0) RENDER_BACKEND.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, 0);
            if (target == GL31.GL_TEXTURE_BUFFER || target == GL32.GL_TEXTURE_2D_MULTISAMPLE || target == GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY) return;
            final boolean rectangle = target == GL31.GL_TEXTURE_RECTANGLE;
            final int wrap = rectangle ? GL12.GL_CLAMP_TO_EDGE : GL11.GL_REPEAT;
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, rectangle ? GL11.GL_LINEAR : GL11.GL_NEAREST_MIPMAP_LINEAR);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_WRAP_S, wrap);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_WRAP_T, wrap);
            RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_WRAP_R, wrap);
            RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            if (!rectangle) RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, 1000);
            RENDER_BACKEND.texParameterf(target, GL12.GL_TEXTURE_MIN_LOD, -1000.0f);
            RENDER_BACKEND.texParameterf(target, GL12.GL_TEXTURE_MAX_LOD, 1000.0f);
            RENDER_BACKEND.texParameteri(target, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            RENDER_BACKEND.texParameteri(target, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_RED);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_G, GL11.GL_GREEN);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_B, GL11.GL_BLUE);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_A, GL11.GL_ALPHA);
            if (!RenderSystem.isGLES()) {
                RENDER_BACKEND.texParameterf(target, GL14.GL_TEXTURE_LOD_BIAS, 0.0f);
                RENDER_BACKEND.texParameterfv(target, GL11.GL_TEXTURE_BORDER_COLOR, TRANSPARENT_BLACK);
            }
            if (RenderSystem.supportsStencilTexturing()) RENDER_BACKEND.texParameteri(target, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_DEPTH_COMPONENT);
            if (RENDER_BACKEND.isAnisotropicSupported()) RENDER_BACKEND.texParameterf(target, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f);
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    /** Flush deferred deletes so the driver can recycle names. */
    static void flushDeferredTextureDeletes() {
        if (!splashComplete || deferredDeleteTextures.isEmpty()) return;
        if (Tracy.ENABLED) Tracy.beginZone(Z_TEX_FLUSH_DELETES);
        try {
            final GLContextState primary = primaryContext();
            final GLContextState[] drawables = drawableContextStates;
            final var it = Int2LongMaps.fastIterator(deferredDeleteTextures);
            while (it.hasNext()) {
                final Int2LongMap.Entry entry = it.next();
                if (entry.getLongValue() == DEFERRED_ATTACHED) continue;
                final int id = entry.getIntKey();
                it.remove();
                RENDER_BACKEND.deleteTextures(id);
                textureTargets.remove(id);
                indexEstablished(id, 0);
                GLSMTextures.clearTextureBindings(primary, id);
                for (int i = 0; i < drawables.length; i++) {
                    GLSMTextures.clearTextureBindings(drawables[i], id);
                }
            }
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    private static final int DEPTH_SLOT = 16;
    private static final int STENCIL_SLOT = 17;
    private static final int FRAMEBUFFER_SLOTS = 18;

    private static int attachmentSlot(int attachment) {
        return switch (attachment) {
            case GL30.GL_DEPTH_ATTACHMENT -> DEPTH_SLOT;
            case GL30.GL_STENCIL_ATTACHMENT -> STENCIL_SLOT;
            default -> attachment >= GL30.GL_COLOR_ATTACHMENT0 && attachment <= GL30.GL_COLOR_ATTACHMENT15 ? attachment - GL30.GL_COLOR_ATTACHMENT0 : -1;
        };
    }

    private static int slotAttachment(int slot) {
        return switch (slot) {
            case DEPTH_SLOT -> GL30.GL_DEPTH_ATTACHMENT;
            case STENCIL_SLOT -> GL30.GL_STENCIL_ATTACHMENT;
            default -> GL30.GL_COLOR_ATTACHMENT0 + slot;
        };
    }

    static boolean beginAttach(int target, int attachment, int texture) {
        final GLContextState glCtx = ctx();
        return beginAttach(glCtx, target == GL30.GL_READ_FRAMEBUFFER ? glCtx.readFramebuffer : glCtx.drawFramebuffer, attachment, texture);
    }

    static boolean beginAttach(GLContextState glCtx, int framebuffer, int attachment, int texture) {
        if (isDeferredDelete(texture)) return false;
        if (framebuffer != 0 && (framebuffer == glCtx.drawFramebuffer || framebuffer == glCtx.readFramebuffer)) glCtx.generations[GEN_FRAMEBUFFER]++;
        TextureInfoCache.INSTANCE.onWrittenOutsideUploads(texture);
        trackFramebufferAttachment(glCtx, framebuffer, attachment, texture);
        return true;
    }

    static void trackFramebufferAttachment(GLContextState glCtx, int framebuffer, int attachment, int texture) {
        if (framebuffer == 0) return;
        if (attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT) {
            trackFramebufferAttachment(glCtx, framebuffer, GL30.GL_DEPTH_ATTACHMENT, texture);
            trackFramebufferAttachment(glCtx, framebuffer, GL30.GL_STENCIL_ATTACHMENT, texture);
            return;
        }
        final int slot = attachmentSlot(attachment);
        if (slot < 0) return;
        int[] slots = glCtx.framebufferTextures.get(framebuffer);
        if (slots == null) {
            if (texture == 0) return;
            slots = new int[FRAMEBUFFER_SLOTS];
            final int[] other = glCtx.framebufferTextures.putIfAbsent(framebuffer, slots);
            if (other != null) slots = other;
        }
        setFramebufferSlot(slots, slot, texture);
    }

    static void setFramebufferSlot(int[] slots, int slot, int texture) {
        final boolean locked = acquireDrawLock();
        try {
            final int previous = slots[slot];
            if (previous == texture) return;
            slots[slot] = texture;
            if (texture != 0) textureFramebufferRefs.addTo(texture, 1);
            if (previous != 0 && textureFramebufferRefs.addTo(previous, -1) == 1) {
                textureFramebufferRefs.remove(previous);
                if (deferredDeleteTextures.get(previous) == DEFERRED_ATTACHED) scheduleRelease(previous);
            }
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    private static void detachFromFramebuffer(GLContextState glCtx, int target, int framebuffer, int texture) {
        final int[] slots = glCtx.framebufferTextures.get(framebuffer);
        if (slots == null) return;
        boolean detached = false;
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != texture) continue;
            RENDER_BACKEND.framebufferTexture2D(target, slotAttachment(slot), GL11.GL_TEXTURE_2D, 0, 0);
            setFramebufferSlot(slots, slot, 0);
            detached = true;
        }
        if (detached) glCtx.generations[GEN_FRAMEBUFFER]++;
    }
}
