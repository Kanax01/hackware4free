package me.hackware.api.util;

import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.util.List;

/**
 * Runtime anti-debug and anti-instrumentation checks.
 * <p>
 * Performs both a one-shot startup check and periodic tick-based checks
 * to detect debugger attachment and Java agent instrumentation.
 */
public final class AntiDebug {

    private static volatile boolean tampered;
    private static int tickCounter;

    /** Check interval in ticks (every ~5 seconds at 20 TPS). */
    private static final int CHECK_INTERVAL = 100;

    private AntiDebug() {}

    /**
     * Run all checks once at startup. Call from mod initializer.
     * If a debugger or agent is detected, {@link #isTampered()} returns true.
     */
    public static void runStartupChecks() {
        if (checkJvmArgs()) {
            tampered = true;
            return;
        }
        if (checkInstrumentationClasses()) {
            tampered = true;
            return;
        }
        if (checkDebuggerAttached()) {
            tampered = true;
        }
    }

    /**
     * Call every client tick. Re-runs lightweight checks periodically
     * to catch late-attach debuggers.
     */
    public static void tick() {
        if (tampered) return;
        if (++tickCounter < CHECK_INTERVAL) return;
        tickCounter = 0;

        if (checkJvmArgs() || checkDebuggerAttached() || checkInstrumentationClasses()) {
            tampered = true;
        }
    }

    /**
     * @return true if any check has ever detected tampering
     */
    public static boolean isTampered() {
        return tampered;
    }

    // ── Individual checks ────────────────────────────────────────────────

    /**
     * Scan JVM input arguments for debugger and agent flags.
     * Catches: -agentlib:jdwp, -javaagent, -agentpath, -Xdebug, -Xrunjdwp
     */
    private static boolean checkJvmArgs() {
        try {
            RuntimeMXBean bean = ManagementFactory.getRuntimeMXBean();
            List<String> args = bean.getInputArguments();
            for (String arg : args) {
                String lower = arg.toLowerCase();
                if (lower.startsWith("-agentlib:jdwp")
                        || lower.startsWith("-javaagent:")
                        || lower.startsWith("-agentpath:")
                        || lower.startsWith("-xdebug")
                        || lower.startsWith("-xrunjdwp")) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // SecurityManager or access error — treat as suspicious
            return true;
        }
        return false;
    }

    /**
     * Check if the Instrumentation API is loaded, indicating a Java agent
     * was attached (either at startup or via late-attach).
     */
    private static boolean checkInstrumentationClasses() {
        try {
            // If this class can be loaded, an agent has been attached
            Class.forName("sun.instrument.InstrumentationImpl");
            return true;
        } catch (ClassNotFoundException e) {
            // Expected — no agent
            return false;
        }
    }

    /**
     * Timing-based debugger detection. A breakpoint or single-step debugger
     * will cause a simple timed block to take far longer than expected.
     */
    private static boolean checkDebuggerAttached() {
        long start = System.nanoTime();
        // Trivial work that should complete in microseconds
        int acc = 0;
        for (int i = 0; i < 1000; i++) {
            acc ^= i;
        }
        long elapsed = System.nanoTime() - start;
        // If > 500ms for trivial loop, something is stepping through
        // Use acc to prevent dead-code elimination
        return elapsed > 500_000_000L && acc != Integer.MIN_VALUE;
    }
}
