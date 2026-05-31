package me.hackware.api.util;

/**
 * Duck interface for {@link net.minecraft.client.GuiMessage} —
 * stores extra metadata (id, timestamp) on chat messages.
 */
import net.minecraft.network.chat.Component;

public interface IGuiMessage {
    String hackware$getText();

    int hackware$getId();
    void hackware$setId(int id);

    long hackware$getTimestamp();
    void hackware$setTimestamp(long timestamp);

    /** Cached head space pixels for this message (avoids recomputation in rewrap). -1 = not yet computed. */
    int hackware$getCachedHeadSpace();
    void hackware$setCachedHeadSpace(int pixels);

    /** Mutate the content of this message (used for deferred duplicate combining). */
    void hackware$setContent(Component content);
}
