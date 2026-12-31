package com.gtnewhorizons.angelica.vulkan.present;

import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.macosx.CoreFoundation;
import org.lwjgl.system.macosx.ObjCRuntime;

final class MacLayer {

    private MacLayer() {}

    static final long PAGE = MemoryUtil.PAGE_SIZE;
    static final int PIXEL_BYTES = 4;
    private static final int ROW_ALIGNMENT = 256;
    private static final int RESIZES_WITH_THE_VIEW = 1 << 1 | 1 << 4;
    private static final long SEND = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
    private static final SharedLibrary SURFACES = framework("IOSurface");
    private static final SharedLibrary GRAPHICS = framework("CoreGraphics");
    private static final long CREATE = symbol(SURFACES, "IOSurfaceCreate");
    private static final long BASE = symbol(SURFACES, "IOSurfaceGetBaseAddress");
    private static final long ROW = symbol(SURFACES, "IOSurfaceGetBytesPerRow");
    private static final long BYTES = symbol(SURFACES, "IOSurfaceGetAllocSize");
    private static final long IN_USE = symbol(SURFACES, "IOSurfaceIsInUse");
    private static final long SET_VALUE = symbol(SURFACES, "IOSurfaceSetValue");
    private static final int PIXEL_FORMAT = 0x42475241;
    private static final long POOL = type("NSAutoreleasePool");
    private static final long TRANSACTION = type("CATransaction");
    private static final long NEW = selector("new");
    private static final long DRAIN = selector("drain");
    private static final long BEGIN = selector("begin");
    private static final long COMMIT = selector("commit");
    private static final long SET_DISABLE_ACTIONS = selector("setDisableActions:");
    private static final long SET_CONTENTS = selector("setContents:");
    private static final long SET_HIDDEN = selector("setHidden:");

    private static SharedLibrary framework(String name) {
        return Library.loadNative(MacLayer.class, "org.lwjgl", "/System/Library/Frameworks/" + name + ".framework/" + name);
    }

    private static long symbol(SharedLibrary library, String name) {
        final long address = library.getFunctionAddress(name);
        if (address == 0L) throw new IllegalStateException("macOS has no " + name);
        return address;
    }

    private static long type(String name) {
        return ObjCRuntime.objc_getClass(name);
    }

    private static long selector(String name) {
        return ObjCRuntime.sel_getUid(name);
    }

    private static long send(long object, String name) {
        return JNI.invokePPP(object, selector(name), SEND);
    }

    private static long send(long object, String name, long value) {
        return JNI.invokePPPP(object, selector(name), value, SEND);
    }

    private static void set(long object, String name, boolean value) {
        JNI.invokePPV(object, selector(name), value, SEND);
    }

    private static long string(String text) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return send(type("NSString"), "stringWithUTF8String:", MemoryUtil.memAddress(stack.UTF8(text)));
        }
    }

    private static long number(int value) {
        return JNI.invokePPP(type("NSNumber"), selector("numberWithInt:"), value, SEND);
    }

    private static void put(long object, String name, long value, String key) {
        JNI.invokePPPPV(object, selector(name), value, string(key), SEND);
    }

    private static void pooled(Runnable action) {
        final long pool = JNI.invokePPP(POOL, NEW, SEND);
        try {
            action.run();
        } finally {
            JNI.invokePPP(pool, DRAIN, SEND);
        }
    }

    static long surface(int width, int height) {
        final long[] made = new long[1];
        pooled(() -> {
            final int row = (width * PIXEL_BYTES + ROW_ALIGNMENT - 1) & -ROW_ALIGNMENT;
            final long bytes = ((long) row * height + PAGE - 1L) & -PAGE;
            final long properties = send(type("NSMutableDictionary"), "dictionary");
            put(properties, "setObject:forKey:", number(width), "IOSurfaceWidth");
            put(properties, "setObject:forKey:", number(height), "IOSurfaceHeight");
            put(properties, "setObject:forKey:", number(PIXEL_BYTES), "IOSurfaceBytesPerElement");
            put(properties, "setObject:forKey:", number(row), "IOSurfaceBytesPerRow");
            put(properties, "setObject:forKey:", number(Math.toIntExact(bytes)), "IOSurfaceAllocSize");
            put(properties, "setObject:forKey:", number(PIXEL_FORMAT), "IOSurfacePixelFormat");
            made[0] = JNI.invokePP(properties, CREATE);
            if (made[0] == 0L) throw new IllegalStateException("IOSurfaceCreate failed for " + width + "x" + height);
            final long srgb = JNI.invokePP(MemoryUtil.memGetAddress(symbol(GRAPHICS, "kCGColorSpaceSRGB")), symbol(GRAPHICS, "CGColorSpaceCreateWithName"));
            final long list = JNI.invokePP(srgb, symbol(GRAPHICS, "CGColorSpaceCopyPropertyList"));
            JNI.invokePPPV(made[0], string("IOSurfaceColorSpace"), list, SET_VALUE);
            CoreFoundation.CFRelease(list);
            CoreFoundation.CFRelease(srgb);
        });
        return made[0];
    }

    static long baseAddress(long surface) {
        return JNI.invokePP(surface, BASE);
    }

    static int bytesPerRow(long surface) {
        return Math.toIntExact(JNI.invokePP(surface, ROW));
    }

    static long allocSize(long surface) {
        return JNI.invokePP(surface, BYTES);
    }

    static boolean isInUse(long surface) {
        return JNI.invokePZ(surface, IN_USE);
    }

    static void release(long surface) {
        CoreFoundation.CFRelease(surface);
    }

    static long attach(long window) {
        final long[] made = new long[1];
        pooled(() -> {
            final long cocoa = SDLProperties.SDL_GetPointerProperty(SDLVideo.SDL_GetWindowProperties(window), SDLVideo.SDL_PROP_WINDOW_COCOA_WINDOW_POINTER, 0L);
            if (cocoa == 0L) throw new IllegalStateException("the window is no Cocoa window");
            final long view = send(cocoa, "contentView");
            set(view, "setWantsLayer:", true);
            final long parent = send(view, "layer");
            if (parent == 0L) throw new IllegalStateException("the window has no layer");
            final long layer = send(type("CALayer"), "new");
            JNI.invokePPV(layer, selector("setAutoresizingMask:"), RESIZES_WITH_THE_VIEW, SEND);
            put(layer, "setValue:forKey:", number(1), "zPosition");
            set(layer, "setOpaque:", true);
            set(layer, "setHidden:", true);
            send(parent, "addSublayer:", layer);
            resize(layer);
            made[0] = layer;
        });
        return made[0];
    }

    static void fit(long layer) {
        final long pool = begin();
        try {
            resize(layer);
        } finally {
            commit(pool);
        }
    }

    private static void resize(long layer) {
        put(layer, "setValue:forKey:", send(send(layer, "superlayer"), "valueForKey:", string("bounds")), "frame");
    }

    static void setContents(long layer, long surface) {
        final long pool = begin();
        try {
            JNI.invokePPPP(layer, SET_CONTENTS, surface, SEND);
            JNI.invokePPV(layer, SET_HIDDEN, surface == 0L, SEND);
        } finally {
            commit(pool);
        }
    }

    private static long begin() {
        final long pool = JNI.invokePPP(POOL, NEW, SEND);
        JNI.invokePPP(TRANSACTION, BEGIN, SEND);
        JNI.invokePPV(TRANSACTION, SET_DISABLE_ACTIONS, true, SEND);
        return pool;
    }

    private static void commit(long pool) {
        JNI.invokePPP(TRANSACTION, COMMIT, SEND);
        JNI.invokePPP(pool, DRAIN, SEND);
    }

    static void detach(long layer) {
        pooled(() -> {
            send(layer, "setContents:", 0L);
            send(layer, "removeFromSuperlayer");
            send(layer, "release");
        });
    }
}
