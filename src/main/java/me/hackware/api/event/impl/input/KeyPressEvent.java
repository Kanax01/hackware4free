package me.hackware.api.event.impl.input;

import me.hackware.api.event.Event;

/**
 * Fired when a key is pressed, released, or repeated.
 * Cancellable — cancelling prevents the key event from propagating.
 */
public class KeyPressEvent extends Event {

    public enum Action { PRESS, RELEASE, REPEAT }

    private final int key;
    private final int scanCode;
    private final Action action;
    private final int modifiers;

    public KeyPressEvent(int key, int scanCode, Action action, int modifiers) {
        this.key = key;
        this.scanCode = scanCode;
        this.action = action;
        this.modifiers = modifiers;
    }

    /** GLFW key code. */
    public int getKey() { return key; }

    /** Platform-specific scan code. */
    public int getScanCode() { return scanCode; }

    /** Whether this is a press, release, or repeat. */
    public Action getAction() { return action; }

    /** Bitfield of held modifier keys (Shift, Ctrl, Alt, Super). */
    public int getModifiers() { return modifiers; }

    public boolean isPress() { return action == Action.PRESS; }
    public boolean isRelease() { return action == Action.RELEASE; }

    public static Action fromGlfw(int action) {
        return switch (action) {
            case 1 -> Action.PRESS;
            case 0 -> Action.RELEASE;
            default -> Action.REPEAT;
        };
    }
}
