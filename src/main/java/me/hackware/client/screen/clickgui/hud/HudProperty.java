package me.hackware.client.screen.clickgui.hud;

import java.util.function.*;

/**
 * Declarative property descriptors for the HUD editor properties panel.
 * Each variant maps to a Material Design–style widget.
 * <p>
 * The properties panel iterates a {@code List<HudProperty>} and renders
 * each item generically — no per-element instanceof chains required.
 */
public sealed interface HudProperty {

    /** Display label shown on the left side of the property row. */
    String label();

    // ────────────────────────────────────────────────────────────────
    //  Read-only info row (label + value text)
    // ────────────────────────────────────────────────────────────────
    record Info(String label, Supplier<String> value) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Material toggle switch (boolean)
    // ────────────────────────────────────────────────────────────────
    record Toggle(String label, BooleanSupplier getter, Consumer<Boolean> setter,
                  String trueLabel, String falseLabel) implements HudProperty {
        public Toggle(String label, BooleanSupplier getter, Consumer<Boolean> setter) {
            this(label, getter, setter, null, null);
        }
    }

    // ────────────────────────────────────────────────────────────────
    //  Number sliders (int, float, double) — numeric field + slider
    // ────────────────────────────────────────────────────────────────
    record IntSlider(String label, IntSupplier getter, IntConsumer setter,
                     int min, int max) implements HudProperty {}

    record FloatSlider(String label, Supplier<Float> getter, Consumer<Float> setter,
                       float min, float max, int decimals) implements HudProperty {}

    record DoubleSlider(String label, Supplier<Double> getter, Consumer<Double> setter,
                        double min, double max, int decimals) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Enum cycle (click to advance through values)
    // ────────────────────────────────────────────────────────────────
    record EnumCycle<E extends Enum<E>>(String label, E[] values,
                                       Supplier<E> getter, Consumer<E> setter,
                                       Function<E, String> displayFn) implements HudProperty {
        /** Display string for the current value. */
        public String displayValue() {
            E val = getter.get();
            return displayFn != null ? displayFn.apply(val) : val.toString();
        }

        /** Advance to the next enum constant (cyclic). */
        public void cycleNext() {
            E current = getter.get();
            for (int i = 0; i < values.length; i++) {
                if (values[i] == current) {
                    setter.accept(values[(i + 1) % values.length]);
                    return;
                }
            }
            setter.accept(values[0]);
        }
    }

    // ────────────────────────────────────────────────────────────────
    //  Color property (swatch + hex input)
    // ────────────────────────────────────────────────────────────────
    record Color(String label, IntSupplier getter, IntConsumer setter) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Text field (full-width, optional syntax highlighting + hint)
    // ────────────────────────────────────────────────────────────────
    record Text(String label, Supplier<String> getter, Consumer<String> setter,
                boolean highlighted, String hint, boolean showPreview) implements HudProperty {
        public Text(String label, Supplier<String> getter, Consumer<String> setter,
                    boolean highlighted, String hint) {
            this(label, getter, setter, highlighted, hint, false);
        }
    }

    // ────────────────────────────────────────────────────────────────
    //  Section divider / header
    // ────────────────────────────────────────────────────────────────
    record Section(String label) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Integer stepper (+/− buttons)
    // ────────────────────────────────────────────────────────────────
    record IntStepper(String label, IntSupplier getter, IntConsumer setter,
                      int min) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Exclude list (multi-select popup with toggleable items)
    // ────────────────────────────────────────────────────────────────
    record ExcludeList(String label, Supplier<java.util.Set<String>> excluded,
                       Consumer<String> toggle,
                       Supplier<java.util.List<String>> allOptions) implements HudProperty {}

    // ────────────────────────────────────────────────────────────────
    //  Factory helpers
    // ────────────────────────────────────────────────────────────────

    /** Create an {@link EnumCycle} from a {@code Class<E>} with default display (enum name). */
    static <E extends Enum<E>> EnumCycle<E> enumCycle(
            String label, Class<E> clazz, Supplier<E> getter, Consumer<E> setter) {
        return new EnumCycle<>(label, clazz.getEnumConstants(), getter, setter, null);
    }

    /** Create an {@link EnumCycle} with a custom display function. */
    static <E extends Enum<E>> EnumCycle<E> enumCycle(
            String label, Class<E> clazz, Supplier<E> getter, Consumer<E> setter,
            Function<E, String> displayFn) {
        return new EnumCycle<>(label, clazz.getEnumConstants(), getter, setter, displayFn);
    }
}
