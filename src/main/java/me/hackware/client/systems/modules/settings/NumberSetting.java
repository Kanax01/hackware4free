package me.hackware.client.systems.modules.settings;

import java.util.function.BooleanSupplier;

public class NumberSetting<N extends Number & Comparable<N>> extends Setting<N> {
    private N min;
    private N max;
    private N step;

    public NumberSetting(String name) {
        super(name);
    }

    public NumberSetting(String name, String description) {
        super(name, description);
    }

    public NumberSetting(String name, N defaultValue) {
        super(name, defaultValue);
    }

    public NumberSetting(String name, String description, N defaultValue) {
        super(name, description, defaultValue);
    }

    // ─── Fluent configuration ───

    public NumberSetting<N> min(N min) { this.min = min; return this; }
    public NumberSetting<N> max(N max) { this.max = max; return this; }
    public NumberSetting<N> step(N step) { this.step = step; return this; }
    public NumberSetting<N> range(N min, N max) { this.min = min; this.max = max; return this; }

    @Override public NumberSetting<N> displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public NumberSetting<N> defaultValue(N defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public NumberSetting<N> description(String description) { super.description(description); return this; }
    @Override public NumberSetting<N> group(String group) { super.group(group); return this; }
    @Override public NumberSetting<N> visible(boolean visible) { super.visible(visible); return this; }
    @Override public NumberSetting<N> visible(BooleanSupplier visible) { super.visible(visible); return this; }

    // ─── Getters ───

    public N getMin() { return min; }
    public N getMax() { return max; }
    public N getStep() { return step; }

    /** Convenience accessors returning primitives for UI / arithmetic. */
    public double doubleValue() { return get() != null ? get().doubleValue() : 0; }
    public double minDouble() { return min != null ? min.doubleValue() : 0; }
    public double maxDouble() { return max != null ? max.doubleValue() : Double.MAX_VALUE; }
    public double stepDouble() { return step != null ? step.doubleValue() : 1; }

    @Override
    public void setValue(N value) {
        double v = value.doubleValue();
        if (step != null) {
            double s = step.doubleValue();
            v = Math.round(v / s) * s;
        }
        if (min != null) v = Math.max(min.doubleValue(), v);
        if (max != null) v = Math.min(max.doubleValue(), v);
        super.setValue(fromDouble(v));
    }

    /** Sets the value from a double primitive (used by UI sliders). */
    public void setFromDouble(double d) {
        setValue(fromDouble(d));
    }

    @SuppressWarnings("unchecked")
    private N fromDouble(double d) {
        N ref = get() != null ? get() : getDefaultValue();
        if (ref == null) ref = min != null ? min : (max != null ? max : step);
        if (ref instanceof Integer) return (N) Integer.valueOf((int) Math.round(d));
        if (ref instanceof Float) return (N) Float.valueOf((float) d);
        return (N) (Double) d;
    }
}
