package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class FactsHud extends HudElement {

    private static final String COLOR_KEY_SUFFIX = ".textColor";
    private static final String STREAMER_KEY_SUFFIX = ".streamerMode";

    private enum Phase { TYPING, HOLDING, ERASING, PAUSE }

    private static final long TYPE_INTERVAL_MS = 35;
    private static final long HOLD_DURATION_MS = 2000;
    private static final long ERASE_INTERVAL_MS = 12;
    private static final long PAUSE_DURATION_MS = 300;

    private final List<String> lines = new ArrayList<>();
    private final List<Integer> remaining = new ArrayList<>();
    private String currentLine = "";
    private int visibleChars = 0;
    private Phase phase = Phase.PAUSE;
    private long lastStepTime = 0;

    private int textColor = 0xFFFFFFFF;
    private boolean streamerMode = false;

    public FactsHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadStreamerMode();
        loadLines();
        loadColor();
        pickNext();
    }

    private void loadLines() {
        String file = streamerMode ? "/assets/hackware/sfw_rants.txt" : "/assets/hackware/rant.txt";
        try (InputStream is = Minecraft.getInstance().getClass()
                .getResourceAsStream(file)) {
            if (is == null) return;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) lines.add(trimmed);
                }
            }
        } catch (Exception ignored) {}
    }

    private void loadColor() {
        Object saved = ConfigManager.get().getHudSetting("hud." + id + COLOR_KEY_SUFFIX, null);
        if (saved instanceof String color && !color.isEmpty()) {
            try {
                this.textColor = 0xFF000000 | Integer.parseInt(color, 16);
            } catch (NumberFormatException ignored) {}
        }
    }

    public int getTextColor() { return textColor; }

    public void setTextColor(int color) {
        this.textColor = color;
        ConfigManager.get().setHudSetting("hud." + id + COLOR_KEY_SUFFIX, String.format("%06X", color & 0x00FFFFFF));
        ConfigManager.get().saveHudSettings();
    }

    public boolean isStreamerMode() { return streamerMode; }

    public void setStreamerMode(boolean streamerMode) {
        this.streamerMode = streamerMode;
        ConfigManager.get().setHudSetting("hud." + id + STREAMER_KEY_SUFFIX, String.valueOf(streamerMode));
        ConfigManager.get().saveHudSettings();
        // Reload lines from the appropriate file
        lines.clear();
        remaining.clear();
        loadLines();
        pickNext();
    }

    private void loadStreamerMode() {
        Object saved = ConfigManager.get().getHudSetting("hud." + id + STREAMER_KEY_SUFFIX, null);
        if (saved instanceof String s && !s.isEmpty()) {
            this.streamerMode = Boolean.parseBoolean(s);
        }
    }

    private void pickNext() {
        if (lines.isEmpty()) {
            currentLine = "";
            return;
        }
        if (remaining.isEmpty()) {
            for (int i = 0; i < lines.size(); i++) remaining.add(i);
            Collections.shuffle(remaining);
        }
        currentLine = lines.get(remaining.remove(remaining.size() - 1));
        visibleChars = 0;
        phase = Phase.TYPING;
        lastStepTime = System.currentTimeMillis();
    }

    private String getDisplayText() {
        long now = System.currentTimeMillis();

        switch (phase) {
            case TYPING -> {
                long elapsed = now - lastStepTime;
                int steps = (int) (elapsed / TYPE_INTERVAL_MS);
                if (steps > 0) {
                    visibleChars = Math.min(visibleChars + steps, currentLine.length());
                    lastStepTime += steps * TYPE_INTERVAL_MS;
                }
                if (visibleChars >= currentLine.length()) {
                    phase = Phase.HOLDING;
                    lastStepTime = now;
                }
            }
            case HOLDING -> {
                if (now - lastStepTime >= HOLD_DURATION_MS) {
                    phase = Phase.ERASING;
                    lastStepTime = now;
                }
            }
            case ERASING -> {
                long elapsed = now - lastStepTime;
                int steps = (int) (elapsed / ERASE_INTERVAL_MS);
                if (steps > 0) {
                    visibleChars = Math.max(visibleChars - steps, 0);
                    lastStepTime += steps * ERASE_INTERVAL_MS;
                }
                if (visibleChars <= 0) {
                    phase = Phase.PAUSE;
                    lastStepTime = now;
                }
            }
            case PAUSE -> {
                if (now - lastStepTime >= PAUSE_DURATION_MS) {
                    pickNext();
                }
            }
        }

        if (currentLine.isEmpty() || visibleChars <= 0) return " ";
        return currentLine.substring(0, visibleChars);
    }

    @Override
    protected void updateSize(Font font) {
        // Size to the longest line so the element doesn't jump around
        int maxW = 0;
        for (String l : lines) {
            int w = font.width(l);
            if (w > maxW) maxW = w;
        }
        width = maxW + 2;
        height = font.lineHeight + 2;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        String text = getDisplayText();
        int color = textColor;
        float alpha = getEditorAlpha();
        if (alpha < 1.0f) {
            int a = (int) (((color >>> 24) & 0xFF) * alpha);
            color = (a << 24) | (color & 0x00FFFFFF);
        }
        graphics.drawString(font, text, x + 1, y + 1, color, true);
    }
}
