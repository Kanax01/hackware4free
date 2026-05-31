package me.hackware.dev;

import java.util.Collections;
import java.util.List;

/**
 * Interface for modules/systems that expose structured debug info
 * to the Debug tab. Each entry is a key-value pair rendered in the
 * module's debug section.
 */
public interface Debuggable {

    /**
     * Returns structured debug entries for the Debug tab.
     * Called every frame when the Debug tab is open; keep cheap.
     * Return empty list when there's nothing interesting to show.
     */
    List<DebugEntry> getDebugEntries();

    record DebugEntry(String key, String value, int color) {
        private static final int DEFAULT_COLOR = 0xFFCCCCCC;

        public DebugEntry(String key, String value) {
            this(key, value, DEFAULT_COLOR);
        }
    }
}
