package me.hackware.api.util;

import net.minecraft.util.FormattedCharSequence;

/**
 * Duck interface for {@link net.minecraft.client.GuiMessage.Line} —
 * stores extra metadata on visible chat lines.
 */
public interface IGuiMessageLine extends IGuiMessage {
    boolean hackware$isStartOfEntry();
    void hackware$setStartOfEntry(boolean start);

    /** The original (un-decorated) content of this line. */
    FormattedCharSequence hackware$getOriginalContent();
    void hackware$setOriginalContent(FormattedCharSequence content);
}
