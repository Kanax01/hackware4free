package me.hackware.client.screen.clickgui.modules;

import me.hackware.client.screen.clickgui.ClickGUIScreen;

import java.util.ArrayList;
import java.util.List;

/**
 * Panel management for the Modules tab.
 */
public class ModulesTab {

    public final ClickGUIScreen screen;
    public final List<Panel> panels = new ArrayList<>();

    public ModulesTab(ClickGUIScreen screen) {
        this.screen = screen;
    }
}
