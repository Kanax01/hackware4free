package me.hackware.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import me.hackware.api.util.IGuiMessage;
import net.minecraft.client.GuiMessage;
import net.minecraft.network.chat.Component;

@Mixin(GuiMessage.class)
public abstract class GuiMessageMixin implements IGuiMessage {
    @Mutable @Shadow @Final private Component content;
    @Unique private int hackware$id;
    @Unique private long hackware$timestamp;
    @Unique private int hackware$cachedHeadSpace = -1;

    @Override
    public String hackware$getText() {
        return content.getString();
    }

    @Override
    public int hackware$getId() {
        return hackware$id;
    }

    @Override
    public void hackware$setId(int id) {
        this.hackware$id = id;
    }

    @Override
    public long hackware$getTimestamp() {
        return hackware$timestamp;
    }

    @Override
    public void hackware$setTimestamp(long timestamp) {
        this.hackware$timestamp = timestamp;
    }

    @Override
    public int hackware$getCachedHeadSpace() {
        return hackware$cachedHeadSpace;
    }

    @Override
    public void hackware$setCachedHeadSpace(int pixels) {
        this.hackware$cachedHeadSpace = pixels;
    }

    @Override
    public void hackware$setContent(Component content) {
        this.content = content;
    }
}
