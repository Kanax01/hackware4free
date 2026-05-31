package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;

public class TpsHud extends TemplateTextHud {

    public TpsHud() {
        super("tps", 4, 18, "TPS: {tps}");
    }

    public TpsHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY, "TPS: {tps}");
    }
}
