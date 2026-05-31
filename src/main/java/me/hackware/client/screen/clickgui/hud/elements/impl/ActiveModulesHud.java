package me.hackware.client.screen.clickgui.hud.elements.impl;

/**
 * Traditional active modules list: length-sorted, active-only, bracketed info
 * strings, and automatic top/bottom growth based on HUD position.
 */
public class ActiveModulesHud extends ModuleListHud {

    public ActiveModulesHud() {
        super("active-modules", 4, 4);
    }

    public ActiveModulesHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
    }

    @Override
    protected boolean defaultShowKeybind() {
        return false;
    }

    @Override
    protected boolean defaultBracketMeta() {
        return true;
    }

    @Override
    protected int defaultAnimationTimeMs() {
        return 160;
    }

    @Override
    protected int defaultMetaColor() {
        return 0xFFFFB3D9;
    }

    @Override
    protected int defaultBracketColor() {
        return 0xFFFF0080;
    }

    @Override
    protected int defaultGradientColor() {
        return 0xFFFF0080;
    }

    @Override
    protected String defaultTitleTemplate() {
        return "Active ({this.length})";
    }
}