package me.hackware.client.systems.modules.settings;

import java.util.List;
import java.util.function.BooleanSupplier;

public class EnumSetting<E extends Enum<E>> extends Setting<E> {
    private Class<E> enumClass;
    private List<E> values;

    public EnumSetting(String name) {
        super(name);
    }

    public EnumSetting(String name, String description) {
        super(name, description);
    }

    public EnumSetting(String name, E defaultValue) {
        super(name);
        defaultValue(defaultValue);
    }

    public EnumSetting(String name, String description, E defaultValue) {
        super(name, description);
        defaultValue(defaultValue);
    }

    @Override
    public EnumSetting<E> defaultValue(E defaultValue) {
        if (enumClass == null) {
            enumClass = (Class<E>) defaultValue.getDeclaringClass();
            values = List.of(enumClass.getEnumConstants());
        }
        super.defaultValue(defaultValue);
        return this;
    }

    @Override public EnumSetting<E> displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public EnumSetting<E> description(String description) { super.description(description); return this; }
    @Override public EnumSetting<E> group(String group) { super.group(group); return this; }
    @Override public EnumSetting<E> visible(boolean visible) { super.visible(visible); return this; }
    @Override public EnumSetting<E> visible(BooleanSupplier visible) { super.visible(visible); return this; }
    @Override public EnumSetting<E> onChanged(Runnable callback) { super.onChanged(callback); return this; }

    public Class<E> getEnumClass() { return enumClass; }
    public List<E> getValues() { return values; }

    public void cycle() {
        int index = values.indexOf(get());
        setValue(values.get((index + 1) % values.size()));
    }

    /** Select a value by its ordinal index within the enum's values list. */
    public void selectByIndex(int index) {
        if (index >= 0 && index < values.size()) {
            setValue(values.get(index));
        }
    }
}
