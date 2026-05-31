package me.hackware.api.event.impl.input;

import me.hackware.api.event.Event;

/**
 * Fired when a mouse button is clicked or released.
 * Cancellable — cancelling prevents the click from propagating.
 */
public class MouseClickEvent extends Event {

    public enum Action { PRESS, RELEASE }

    private final int button;
    private final Action action;
    private final int modifiers;

    public MouseClickEvent(int button, Action action, int modifiers) {
        this.button = button;
        this.action = action;
        this.modifiers = modifiers;
    }

    /** GLFW mouse button (0 = left, 1 = right, 2 = middle, etc.). */
    public int getButton() { return button; }

    public Action getAction() { return action; }
    public int getModifiers() { return modifiers; }

    public boolean isPress() { return action == Action.PRESS; }
    public boolean isRelease() { return action == Action.RELEASE; }
    public boolean isLeftClick() { return button == 0; }
    public boolean isRightClick() { return button == 1; }
    public boolean isMiddleClick() { return button == 2; }

    public static Action fromGlfw(int action) {
        return action == 1 ? Action.PRESS : Action.RELEASE;
    }
}
