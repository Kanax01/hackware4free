package me.hackware.api.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Monitors the render (main) thread and dumps its stack trace when it appears
 * stuck.  The render thread calls {@link #heartbeat()} at the start of each
 * game tick.  A daemon watchdog thread checks whether a heartbeat was received
 * within {@link #TIMEOUT_MS} milliseconds; if not, it logs the full stack
 * trace of the render thread so we can see exactly where it is blocked.
 */
public final class RenderThreadWatchdog {

    private static final Logger LOG = LoggerFactory.getLogger("RenderThreadWatchdog");

    /** How long (ms) without a heartbeat before we consider the thread stuck. */
    private static final long TIMEOUT_MS = 8_000;

    /** Minimum interval (ms) between successive stack-trace dumps. */
    private static final long DUMP_COOLDOWN_MS = 15_000;

    private static volatile long lastHeartbeat = System.currentTimeMillis();
    private static volatile Thread renderThread;
    private static volatile boolean started = false;

    private RenderThreadWatchdog() {}

    /**
     * Call this from the render thread every tick.  First call also captures
     * the render-thread reference and starts the watchdog.
     */
    public static void heartbeat() {
        lastHeartbeat = System.currentTimeMillis();
        if (!started) {
            renderThread = Thread.currentThread();
            started = true;
            Thread watchdog = new Thread(RenderThreadWatchdog::watchdogLoop, "hackware-render-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
            LOG.info("[Watchdog] Started — monitoring render thread '{}'", renderThread.getName());
        }
    }

    private static void watchdogLoop() {
        long lastDumpTime = 0;
        while (true) {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                return;
            }

            long elapsed = System.currentTimeMillis() - lastHeartbeat;
            if (elapsed < TIMEOUT_MS) continue;

            // Cooldown: don't spam dumps
            long now = System.currentTimeMillis();
            if (now - lastDumpTime < DUMP_COOLDOWN_MS) continue;
            lastDumpTime = now;

            Thread rt = renderThread;
            if (rt == null) continue;

            StackTraceElement[] stack = rt.getStackTrace();
            StringBuilder sb = new StringBuilder();
            sb.append("[Watchdog] Render thread has not responded for ")
              .append(elapsed / 1000).append("s!  Stack trace:\n");
            for (StackTraceElement frame : stack) {
                sb.append("    at ").append(frame).append('\n');
            }

            // Also dump ForkJoinPool.commonPool thread states
            sb.append("\n[Watchdog] ForkJoinPool.commonPool info:\n");
            sb.append("    parallelism=").append(java.util.concurrent.ForkJoinPool.commonPool().getParallelism())
              .append("  active=").append(java.util.concurrent.ForkJoinPool.commonPool().getActiveThreadCount())
              .append("  running=").append(java.util.concurrent.ForkJoinPool.commonPool().getRunningThreadCount())
              .append("  queued=").append(java.util.concurrent.ForkJoinPool.commonPool().getQueuedTaskCount())
              .append("  poolSize=").append(java.util.concurrent.ForkJoinPool.commonPool().getPoolSize())
              .append("  steal=").append(java.util.concurrent.ForkJoinPool.commonPool().getStealCount())
              .append('\n');

            // Dump all thread stack traces for complete picture
            sb.append("\n[Watchdog] All threads:\n");
            for (var entry : Thread.getAllStackTraces().entrySet()) {
                Thread t = entry.getKey();
                sb.append("  \"").append(t.getName())
                  .append("\" state=").append(t.getState())
                  .append(" daemon=").append(t.isDaemon()).append('\n');
                for (StackTraceElement frame : entry.getValue()) {
                    sb.append("      at ").append(frame).append('\n');
                }
            }

            LOG.error(sb.toString());
        }
    }
}
