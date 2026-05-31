package me.hackware.client.mixin;

import me.hackware.api.util.IGuiMessageLine;
import net.minecraft.client.GuiMessage;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(GuiMessage.Line.class)
public abstract class GuiMessageLineMixin implements IGuiMessageLine {
    @Shadow @Final private FormattedCharSequence content;
    @Unique private int hackware$id;
    @Unique private long hackware$timestamp;
    @Unique private boolean hackware$startOfEntry;
    @Unique private FormattedCharSequence hackware$originalContent;
    @Unique private int hackware$cachedHeadSpace = -1;

    @Override
    public String hackware$getText() {
        StringBuilder sb = new StringBuilder();
        content.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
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
    public boolean hackware$isStartOfEntry() {
        return hackware$startOfEntry;
    }

    @Override
    public void hackware$setStartOfEntry(boolean start) {
        this.hackware$startOfEntry = start;
    }

    @Override
    public FormattedCharSequence hackware$getOriginalContent() {
        return hackware$originalContent;
    }

    @Override
    public void hackware$setOriginalContent(FormattedCharSequence content) {
        this.hackware$originalContent = content;
    }

    @Override
    public int hackware$getCachedHeadSpace() {
        return hackware$cachedHeadSpace;
    }

    @Override
    public void hackware$setCachedHeadSpace(int pixels) {
        this.hackware$cachedHeadSpace = pixels;
    }
}
