package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import lombok.Getter;

public class TextureBinding implements ISettableState<TextureBinding> {
    @Getter protected int binding;
    @Getter protected int target;
    @Getter protected int bufferBinding;
    protected TextureInfo info;

    public void setBinding(int binding) {
        setBinding(binding, 0);
    }

    public void setBinding(int binding, int target) {
        this.binding = binding;
        this.target = target;
        this.info = null;
    }

    public void setBufferBinding(int bufferBinding) {
        this.bufferBinding = bufferBinding;
    }

    public TextureInfo getOrResolveInfo() {
        TextureInfo resolved = info;
        if (resolved == null) {
            resolved = TextureInfoCache.INSTANCE.getInfo(binding);
            info = resolved;
        }
        return resolved;
    }

    @Override
    public TextureBinding set(TextureBinding state) {
        this.binding = state.binding;
        this.target = state.target;
        this.bufferBinding = state.bufferBinding;
        this.info = null;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof TextureBinding textureBinding)) return false;
        return binding == textureBinding.binding && bufferBinding == textureBinding.bufferBinding;
    }
    @Override
    public TextureBinding copy() {
        return new TextureBinding().set(this);
    }
}
