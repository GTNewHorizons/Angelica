package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;

public class TextureBinding implements ISettableState<TextureBinding> {
    protected final int[] bindings = new int[TextureTargets.TARGET_COUNT];
    private int targetIndex = TextureTargets.TEXTURE_2D;
    private int backendTargets;
    protected TextureInfo info;

    public int getBinding() {
        return bindings[targetIndex];
    }

    public int getTarget() {
        return TextureTargets.target(targetIndex);
    }

    public int lastTargetIndex() {
        return targetIndex;
    }

    public int getBinding(int target) {
        final int index = TextureTargets.index(target);
        if (index < 0) throw new UnsupportedOperationException("Not a texture binding target: 0x" + Integer.toHexString(target));
        return bindings[index];
    }

    public int getBindingAt(int index) {
        return bindings[index];
    }

    public int getBufferBinding() {
        return bindings[TextureTargets.TEXTURE_BUFFER];
    }

    public void setBinding(int binding, int target) {
        final int index = TextureTargets.index(target);
        setBindingAt(index, binding);
        this.targetIndex = index;
    }

    public void setBufferBinding(int bufferBinding) {
        setBindingAt(TextureTargets.TEXTURE_BUFFER, bufferBinding);
    }

    public void storeBindingAt(int index, int binding) {
        bindings[index] = binding;
        if (binding != 0) backendTargets |= 1 << index;
        else backendTargets &= ~(1 << index);
        if (index == targetIndex) this.info = null;
    }

    private void setBindingAt(int index, int binding) {
        storeBindingAt(index, binding);
        this.info = null;
    }

    public void clearBinding(int id) {
        for (int i = 0; i < TextureTargets.TARGET_COUNT; i++) {
            if (bindings[i] == id) bindings[i] = 0;
        }
        this.info = null;
    }

    public boolean backendMayHold(int index) {
        return (backendTargets & (1 << index)) != 0;
    }

    public void markBackendMatches() {
        int held = 0;
        for (int i = 0; i < TextureTargets.TARGET_COUNT; i++) {
            if (bindings[i] != 0) held |= 1 << i;
        }
        backendTargets = held;
    }

    public TextureInfo getOrResolveInfo() {
        TextureInfo resolved = info;
        if (resolved == null) {
            resolved = TextureInfoCache.INSTANCE.getInfo(getBinding());
            info = resolved;
        }
        return resolved;
    }

    @Override
    public TextureBinding set(TextureBinding state) {
        System.arraycopy(state.bindings, 0, bindings, 0, TextureTargets.TARGET_COUNT);
        this.targetIndex = state.targetIndex;
        this.info = null;
        return this;
    }

    public void restoreSavedFrom(TextureBinding state) {
        for (int i = 0; i < TextureTargets.TARGET_COUNT; i++) {
            if (TextureTargets.savedByTextureBit(i)) bindings[i] = state.bindings[i];
        }
        this.targetIndex = state.targetIndex;
        this.info = null;
    }

    public boolean savedSameAs(TextureBinding state) {
        if (targetIndex != state.targetIndex) return false;
        for (int i = 0; i < TextureTargets.TARGET_COUNT; i++) {
            if (TextureTargets.savedByTextureBit(i) && bindings[i] != state.bindings[i]) return false;
        }
        return true;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof TextureBinding textureBinding)) return false;
        for (int i = 0; i < TextureTargets.TARGET_COUNT; i++) {
            if (bindings[i] != textureBinding.bindings[i]) return false;
        }
        return true;
    }

    @Override
    public TextureBinding copy() {
        return new TextureBinding().set(this);
    }
}
