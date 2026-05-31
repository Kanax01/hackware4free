package me.hackware.client.screen.clickgui;

import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.StringSetting;

/** Mutable state for an in-progress text-input field (NumberSetting, StringSetting, or ColorSetting). */
public class TextInputState {
    public final Setting<?> setting;
    public StringBuilder text;
    public int cursor;      // caret position (0 = before first char)
    public int selStart;    // selection anchor (-1 = no selection)
    public int scrollOffset; // horizontal scroll in pixels

    public TextInputState(NumberSetting<?> num) {
        this.setting = num;
        String val = GuiUtils.formatNumber(num.doubleValue(), num.stepDouble());
        this.text = new StringBuilder(val);
        this.cursor = val.length();
        this.selStart = -1;
    }

    public TextInputState(StringSetting str) {
        this.setting = str;
        String val = str.get() != null ? str.get() : "";
        this.text = new StringBuilder(val);
        this.cursor = val.length();
        this.selStart = -1;
    }

    /** Color picker row edit: row index >= 0, isHex for HEX mode row 0. */
    public int colorPickerRow = -1;
    public boolean isHex = false;

    public TextInputState(ColorSetting cs, int row, String initialText, boolean hex) {
        this.setting = cs;
        this.text = new StringBuilder(initialText);
        this.cursor = initialText.length();
        this.selStart = 0; // select all initially
        this.colorPickerRow = row;
        this.isHex = hex;
    }

    /** Map color picker row edit. */
    public TextInputState(MapSetting<?, ?> ms, int row, String initialText, boolean hex) {
        this.setting = ms;
        this.text = new StringBuilder(initialText);
        this.cursor = initialText.length();
        this.selStart = 0; // select all initially
        this.colorPickerRow = row;
        this.isHex = hex;
    }

    public boolean isNumeric() { return setting instanceof NumberSetting<?> || (colorPickerRow >= 0 && !isHex); }

    /** Returns the ordered selection range [min, max], or null if no selection. */
    public int[] selection() {
        if (selStart < 0 || selStart == cursor) return null;
        return new int[]{Math.min(selStart, cursor), Math.max(selStart, cursor)};
    }

    /** Delete the selected text, collapse cursor to start. */
    public void deleteSelection() {
        int[] sel = selection();
        if (sel == null) return;
        text.delete(sel[0], sel[1]);
        cursor = sel[0];
        selStart = -1;
    }

    public void selectAll() {
        selStart = 0;
        cursor = text.length();
    }
}
