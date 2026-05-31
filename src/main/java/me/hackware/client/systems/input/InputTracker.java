package me.hackware.client.systems.input;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.input.KeyPressEvent;
import me.hackware.api.event.impl.input.MouseClickEvent;
import me.hackware.client.systems.modules.settings.KeybindSetting;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class InputTracker {

    private static final InputTracker INSTANCE = new InputTracker();

    private final Set<Integer> downInputs = new HashSet<>();
    private final Map<Integer, Integer> pendingPresses = new HashMap<>();
    private boolean initialized;

    private InputTracker() {
    }

    public static InputTracker get() {
        return INSTANCE;
    }

    public void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        EventBus.get().register(this);
    }

    public boolean isDown(int code) {
        return downInputs.contains(code);
    }

    public int getPressCount(int code) {
        return pendingPresses.getOrDefault(code, 0);
    }

    public void clearPress(int code) {
        pendingPresses.remove(code);
    }

    @SubscribeEvent
    private void onKeyPress(KeyPressEvent event) {
        int code = event.getKey();
        if (code < 0) {
            return;
        }

        if (event.isPress()) {
            downInputs.add(code);
            pendingPresses.merge(code, 1, Integer::sum);
            return;
        }

        if (event.isRelease()) {
            downInputs.remove(code);
        }
    }

    @SubscribeEvent
    private void onMouseClick(MouseClickEvent event) {
        int code = KeybindSetting.fromMouseButton(event.getButton());
        if (event.isPress()) {
            downInputs.add(code);
            pendingPresses.merge(code, 1, Integer::sum);
            return;
        }

        if (event.isRelease()) {
            downInputs.remove(code);
        }
    }
}
