package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;

public class PingHud extends TemplateTextHud {

    public PingHud() {
        super("ping", 4, 32, "Ping: {ping}ms");
    }

    public PingHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY, "Ping: {ping}ms");
    }
}
