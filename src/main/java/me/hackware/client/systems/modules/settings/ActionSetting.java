package me.hackware.client.systems.modules.settings;

/**
 * A clickable button setting that runs an action when clicked in the GUI.
 * Has no persistent value — it exists purely as a UI trigger.
 */
public class ActionSetting extends Setting<Void> {

    private final Runnable action;

    public ActionSetting(String name, String description, Runnable action) {
        super(name, description);
        this.action = action;
    }

    public void run() {
        if (action != null) action.run();
    }

    @Override
    public void setValue(Void value) {}
}
