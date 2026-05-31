package me.hackware.client.screen;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

/**
 * Vanilla slider widget used for AutoReconnect delay controls on the disconnected screen.
 */
public class AutoReconnectDelaySlider extends AbstractSliderButton {

    private final DoubleSupplier secondsSupplier;
    private final DoubleConsumer secondsSetter;
    private final int maxSeconds;

    public AutoReconnectDelaySlider(int width, int height, int maxSeconds,
                                    DoubleSupplier secondsSupplier, DoubleConsumer secondsSetter) {
        super(0, 0, width, height, Component.literal(""), normalizeSeconds(secondsSupplier.getAsDouble(), maxSeconds));
        this.secondsSupplier = secondsSupplier;
        this.secondsSetter = secondsSetter;
        this.maxSeconds = maxSeconds;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.literal("Delay: " + getSecondsFromValue() + "s"));
    }

    @Override
    protected void applyValue() {
        int seconds = getSecondsFromValue();
        secondsSetter.accept((double) seconds);
        value = normalizeSeconds(seconds, maxSeconds);
        updateMessage();
    }

    /** Syncs the slider position from the external supplier (e.g. after setting change). */
    public void sync() {
        double normalized = normalizeSeconds(secondsSupplier.getAsDouble(), maxSeconds);
        if (Math.abs(value - normalized) < 0.001) return;
        value = normalized;
        updateMessage();
    }

    private int getSecondsFromValue() {
        return Mth.clamp((int) Math.round(value * maxSeconds), 0, maxSeconds);
    }

    private static double normalizeSeconds(double seconds, int maxSeconds) {
        int rounded = Mth.clamp((int) Math.round(seconds), 0, maxSeconds);
        return (double) rounded / (double) maxSeconds;
    }
}
