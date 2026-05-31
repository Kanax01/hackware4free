package me.hackware.client.screen.clickgui;

import java.util.Set;

import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.SettingGroup;

/**
 * Static utility methods shared across the ClickGUI system.
 */
public final class GuiUtils {

    private GuiUtils() {}

    /** Animate a float value toward a target at the given speed (per frame). Negative speed = snap. */
    public static float animateToward(float current, float target, float speed) {
        if (speed <= 0) return target;
        if (target > current) return Math.min(current + speed, target);
        if (target < current) return Math.max(current - speed, target);
        return current;
    }

    /**
     * Animate toward a target so the value effectively settles within the given duration.
     * Negative/zero duration or delta snaps immediately.
     */
    public static float animateTowardTimed(float current, float target, float deltaMs, float durationMs) {
        if (durationMs <= 0f || deltaMs <= 0f) return target;
        float factor = 1f - (float) Math.pow(0.001f, deltaMs / durationMs);
        float next = current + (target - current) * factor;
        return Math.abs(target - next) < 0.5f ? target : next;
    }

    /** Ease-in-out cubic for smooth expand/collapse animation. */
    public static float easeInOutCubic(float t) {
        return t < 0.5f ? 4f * t * t * t : 1f - (float) Math.pow(-2f * t + 2f, 3) / 2f;
    }

    /** Linearly interpolate between two ARGB colors by factor t (0 = a, 1 = b). */
    public static int lerpColor(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int aA = (a >>> 24) & 0xFF, aR = (a >> 16) & 0xFF, aG = (a >> 8) & 0xFF, aB = a & 0xFF;
        int bA = (b >>> 24) & 0xFF, bR = (b >> 16) & 0xFF, bG = (b >> 8) & 0xFF, bB = b & 0xFF;
        int rA = aA + (int)((bA - aA) * t);
        int rR = aR + (int)((bR - aR) * t);
        int rG = aG + (int)((bG - aG) * t);
        int rB = aB + (int)((bB - aB) * t);
        return (rA << 24) | (rR << 16) | (rG << 8) | rB;
    }

    /** Apply an opacity multiplier to the alpha channel of an ARGB color. */
    public static int applyAlpha(int argb, float opacity) {
        int a = (int) (((argb >>> 24) & 0xFF) * opacity);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static String formatNumber(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((int) value);
        }
        return String.format("%.1f", value);
    }

    /** Formats a number with enough decimal places to represent the given step size. */
    public static String formatNumber(double value, double step) {
        if (step <= 0 || Double.isInfinite(step) || Double.isNaN(step)) {
            return formatNumber(value);
        }
        int decimals = decimalPlaces(step);
        if (decimals == 0) {
            return String.valueOf((long) Math.round(value));
        }
        return String.format("%."+decimals+"f", value);
    }

    /** Returns the number of meaningful decimal places in a step value. */
    private static int decimalPlaces(double step) {
        // Use float-precision string if the value round-trips through float unchanged,
        // which avoids float→double artefacts like 0.1f → 0.10000000149011612.
        float asFloat = (float) step;
        String s = (asFloat == step) ? Float.toString(asFloat) : Double.toString(step);
        int dot = s.indexOf('.');
        if (dot < 0) return 0;
        // trim trailing zeros
        int end = s.length() - 1;
        while (end > dot && s.charAt(end) == '0') end--;
        return end - dot;
    }

    /** Find the next word boundary in the given direction (-1 = left, +1 = right). */
    public static int findWordBoundary(String text, int pos, int direction) {
        if (direction < 0) {
            if (pos <= 0) return 0;
            pos--;
            while (pos > 0 && !Character.isLetterOrDigit(text.charAt(pos))) pos--;
            while (pos > 0 && Character.isLetterOrDigit(text.charAt(pos - 1))) pos--;
            return pos;
        } else {
            if (pos >= text.length()) return text.length();
            while (pos < text.length() && !Character.isLetterOrDigit(text.charAt(pos))) pos++;
            while (pos < text.length() && Character.isLetterOrDigit(text.charAt(pos))) pos++;
            return pos;
        }
    }

    /** Convert HSV (h=0-360, s=0-1, v=0-1) to packed 0xRRGGBB. */
    public static int hsvToRgb(float h, float s, float v) {
        h = ((h % 360) + 360) % 360;
        float c = v * s;
        float x = c * (1 - Math.abs((h / 60) % 2 - 1));
        float m = v - c;
        float r, g, b;
        if (h < 60)       { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else               { r = c; g = 0; b = x; }
        int ri = Math.clamp((int)((r + m) * 255 + 0.5f), 0, 255);
        int gi = Math.clamp((int)((g + m) * 255 + 0.5f), 0, 255);
        int bi = Math.clamp((int)((b + m) * 255 + 0.5f), 0, 255);
        return (ri << 16) | (gi << 8) | bi;
    }

    /** Convert RGB (0-255 each) to HSV [h=0-360, s=0-1, v=0-1]. */
    public static float[] rgbToHsv(int r, int g, int b) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float d = max - min;
        float h = 0, s = max == 0 ? 0 : d / max, v = max;
        if (d != 0) {
            if (max == rf) h = 60 * (((gf - bf) / d) % 6);
            else if (max == gf) h = 60 * ((bf - rf) / d + 2);
            else h = 60 * ((rf - gf) / d + 4);
            if (h < 0) h += 360;
        }
        return new float[]{h, s, v};
    }

    /** Convert RGB (0-255 each) to HSL [h=0-360, s=0-1, l=0-1]. */
    public static float[] rgbToHsl(int r, int g, int b) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float d = max - min;
        float l = (max + min) / 2;
        float h = 0, s = 0;
        if (d != 0) {
            s = l > 0.5f ? d / (2 - max - min) : d / (max + min);
            if (max == rf) h = 60 * (((gf - bf) / d) % 6);
            else if (max == gf) h = 60 * ((bf - rf) / d + 2);
            else h = 60 * ((rf - gf) / d + 4);
            if (h < 0) h += 360;
        }
        return new float[]{h, s, l};
    }

    /** Converts HSL to packed 0xRRGGBB. h=0-360, s/l=0-1. */
    public static int hslToRgb(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s;
        float hPrime = (((h % 360) + 360) % 360) / 60f;
        float x = c * (1 - Math.abs(hPrime % 2 - 1));
        float r1, g1, b1;
        if (hPrime < 1)      { r1 = c; g1 = x; b1 = 0; }
        else if (hPrime < 2) { r1 = x; g1 = c; b1 = 0; }
        else if (hPrime < 3) { r1 = 0; g1 = c; b1 = x; }
        else if (hPrime < 4) { r1 = 0; g1 = x; b1 = c; }
        else if (hPrime < 5) { r1 = x; g1 = 0; b1 = c; }
        else                 { r1 = c; g1 = 0; b1 = x; }
        float m = l - c / 2;
        int ri = Math.clamp(Math.round((r1 + m) * 255), 0, 255);
        int gi = Math.clamp(Math.round((g1 + m) * 255), 0, 255);
        int bi = Math.clamp(Math.round((b1 + m) * 255), 0, 255);
        return (ri << 16) | (gi << 8) | bi;
    }

    /** Recursively adds all descendants of a SettingGroup to the given set. */
    public static void addAllDescendants(SettingGroup group, Set<Setting<?>> set) {
        for (Setting<?> child : group.getChildren()) {
            set.add(child);
            if (child instanceof SettingGroup sg) {
                addAllDescendants(sg, set);
            }
        }
    }
}
