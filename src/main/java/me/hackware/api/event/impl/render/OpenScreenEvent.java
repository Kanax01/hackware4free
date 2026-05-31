package me.hackware.api.event.impl.render;

import me.hackware.api.event.Event;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

/**
 * Fired when a screen is about to be opened (or closed).
 * Cancellable — cancelling prevents the screen change.
 */
public class OpenScreenEvent extends Event {

    @Nullable
    private final Screen screen;

    public OpenScreenEvent(@Nullable Screen screen) {
        this.screen = screen;
    }

    /**
     * The screen being opened, or {@code null} if a screen is being closed
     * (returning to the game).
     */
    @Nullable
    public Screen getScreen() {
        return screen;
    }
}
