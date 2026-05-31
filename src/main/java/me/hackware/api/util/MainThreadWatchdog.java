package me.hackware.api.util;

import me.hackware.client.HackwareClient;

/**
 * A daemon watchdog thread that monitors the main (render) thread.
 * <p>
 * The main thread must call {@link #tick()} each frame. If no tick arrives
 * within the configured stall threshold, the watchdog dumps the main thread's
 * full stack trace to the log — showing exactly where the thread is stuck.
 * <p>
 * After logging, it waits for the thread to resume (or logs again every
 * {@code REPEAT_INTERVAL_MS} while still stalled).
 */
public final class MainThreadWatchdog {

    /** How long (ms) the main thread can go without ticking before we log. */
    private static final long STALL_THRESHOLD_MS = 1_000;

    /** Minimum interval between repeated stack dumps while still stalled. */
    private static final long REPEAT_INTERVAL_MS = 10_000;

    private static volatile long lastTickTime;
    private static Thread mainThread;
    private static volatile boolean running;

    private MainThreadWatchdog() {}

    /**
     * Start the watchdog. Call once during mod init from the main thread.
     */
    public static void start() {
        mainThread = Thread.currentThread();
        lastTickTime = System.currentTimeMillis();
        running = true;

        Thread watchdog = new Thread(MainThreadWatchdog::watchdogLoop, "hackware-watchdog");
        watchdog.setDaemon(true);
        watchdog.setPriority(Thread.MAX_PRIORITY);
        watchdog.start();

        HackwareClient.LOGGER.info("[Watchdog] Started (stall threshold: {}ms)", STALL_THRESHOLD_MS);
    }

    /**
     * Call every frame/tick from the main thread to reset the watchdog timer.
     */
    public static void tick() {
        lastTickTime = System.currentTimeMillis();
    }

    /**
     * Stop the watchdog (e.g. on shutdown).
     */
    public static void stop() {
        running = false;
    }

    private static void watchdogLoop() {
        long lastDumpTime = 0;

        while (running) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                break;
            }

            long now = System.currentTimeMillis();
            long elapsed = now - lastTickTime;

            if (elapsed > STALL_THRESHOLD_MS && mainThread != null) {
                if (now - lastDumpTime >= REPEAT_INTERVAL_MS) {
                    lastDumpTime = now;
                    dumpMainThread(elapsed);
                }
            }
        }
    }

    private static void dumpMainThread(long stalledMs) {
        StackTraceElement[] stack = mainThread.getStackTrace();

        StringBuilder sb = new StringBuilder();
        sb.append("\n╔══════════════════════════════════════════════════════════════\n");
        sb.append("║  MAIN THREAD STALL DETECTED  —  no tick for ").append(stalledMs).append("ms\n");
        sb.append("║  Thread state: ").append(mainThread.getState()).append("\n");
        sb.append("╠══════════════════════════════════════════════════════════════\n");

        for (StackTraceElement frame : stack) {
            sb.append("║  at ").append(frame).append("\n");
        }

        sb.append("╚══════════════════════════════════════════════════════════════");

        HackwareClient.LOGGER.error(sb.toString());
    }
}
