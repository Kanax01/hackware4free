package me.hackware.api.event;

import java.util.Arrays;

/**
 * Custom micro-benchmark for the Hackware EventBus.
 * Modeled after <a href="https://github.com/nvsreup/kevin/tree/main/benchmarks">kevin benchmarks</a>.
 *
 * <p>Uses median ± half-range reporting, warmup iterations, and a volatile
 * sink to prevent dead-code elimination (same role as JMH Blackhole).
 *
 * <p>Run with: {@code ./gradlew benchmarkEventBus}
 */
public final class EventBusBenchmark {

    // ─── Config (matches kevin style) ────────────────────────────

    private static final int LISTENERS = 200;
    private static final int WARMUP_ITERATIONS = 50;
    private static final int MEASURE_ITERATIONS = 50;

    // ─── DCE prevention (volatile sink, same idea as Blackhole) ──

    private static volatile int sink;

    public static void consume(int value) {
        sink = value;
    }

    // ─── Dummy events ────────────────────────────────────────────

    public static class SimpleEvent extends Event {}

    public static class ChildEvent extends SimpleEvent {}

    // ─── Listener classes ────────────────────────────────────────

    public static class BenchListener {
        @SubscribeEvent
        public void onEvent(SimpleEvent event) {
            consume(Integer.bitCount(Integer.parseInt("123")));
        }
    }

    public static class NoOpListener {
        public int count;

        @SubscribeEvent
        public void onEvent(SimpleEvent event) {
            count++;
        }
    }

    public static class HighPriorityListener {
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onEvent(SimpleEvent event) {
            consume(Integer.bitCount(Integer.parseInt("123")));
        }
    }

    public static class CancellingListener {
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onEvent(SimpleEvent event) {
            event.cancel();
        }
    }

    public static class ChildListener {
        @SubscribeEvent
        public void onEvent(ChildEvent event) {
            consume(Integer.bitCount(Integer.parseInt("123")));
        }
    }

    public static class ParentListener {
        @SubscribeEvent
        public void onEvent(SimpleEvent event) {
            consume(Integer.bitCount(Integer.parseInt("123")));
        }
    }

    // ─── Benchmark interface ─────────────────────────────────────

    @FunctionalInterface
    interface IBenchmark {
        void run();
    }

    // ─── Harness (kevin-style: median ± half-range) ──────────────

    private static void runBenchmark(String name, Runnable prepare, IBenchmark body) {
        prepare.run();

        long[] timings = new long[MEASURE_ITERATIONS];
        long minTime = Long.MAX_VALUE;
        long maxTime = Long.MIN_VALUE;

        for (int i = 0; i < WARMUP_ITERATIONS + MEASURE_ITERATIONS; i++) {
            long nanos = System.nanoTime();
            body.run();
            long delta = System.nanoTime() - nanos;

            if (i >= WARMUP_ITERATIONS) {
                int idx = i - WARMUP_ITERATIONS;
                timings[idx] = delta;
                minTime = Math.min(minTime, delta);
                maxTime = Math.max(maxTime, delta);
            }
        }

        long median = median(timings);
        double medianUs = median / 1000.0;
        double errorUs = (maxTime - minTime) / 2000.0;
        double perListenerNs = (double) median / LISTENERS;

        System.out.printf("  %-45s  %10.2f us  ± %8.2f us  |  ~%.1f ns/listener%n",
                name, medianUs, errorUs, perListenerNs);
    }

    private static long median(long... nums) {
        Arrays.sort(nums);
        int length = nums.length;
        if (length % 2 == 0) {
            return (nums[length / 2 - 1] + nums[length / 2]) / 2L;
        } else {
            return nums[length / 2];
        }
    }

    // ─── Individual benchmarks ───────────────────────────────────

    private static void benchPost200Listeners() {
        runBenchmark("post (200 listeners)",
                () -> {
                    EventBus.get().clear();
                    for (int i = 0; i < LISTENERS; i++) {
                        EventBus.get().register(new BenchListener());
                    }
                },
                () -> EventBus.get().post(new SimpleEvent())
        );
    }

    private static void benchPost200HighPriority() {
        runBenchmark("post (200 HIGHEST priority listeners)",
                () -> {
                    EventBus.get().clear();
                    for (int i = 0; i < LISTENERS; i++) {
                        EventBus.get().register(new HighPriorityListener());
                    }
                },
                () -> EventBus.get().post(new SimpleEvent())
        );
    }

    private static void benchPostCancelled() {
        runBenchmark("post (1 canceller + 199 listeners)",
                () -> {
                    EventBus.get().clear();
                    EventBus.get().register(new CancellingListener());
                    for (int i = 0; i < LISTENERS - 1; i++) {
                        EventBus.get().register(new BenchListener());
                    }
                },
                () -> {
                    SimpleEvent e = new SimpleEvent();
                    EventBus.get().post(e);
                }
        );
    }

    private static void benchPostHierarchy() {
        runBenchmark("post (100 child + 100 parent listeners)",
                () -> {
                    EventBus.get().clear();
                    for (int i = 0; i < LISTENERS / 2; i++) {
                        EventBus.get().register(new ChildListener());
                        EventBus.get().register(new ParentListener());
                    }
                },
                () -> EventBus.get().post(new ChildEvent())
        );
    }

    private static void benchPostNoListeners() {
        runBenchmark("post (0 listeners, cold path)",
                () -> EventBus.get().clear(),
                () -> EventBus.get().post(new SimpleEvent())
        );
    }

    private static void benchPostSingleListener() {
        runBenchmark("post (1 listener, best case)",
                () -> {
                    EventBus.get().clear();
                    EventBus.get().register(new BenchListener());
                },
                () -> EventBus.get().post(new SimpleEvent())
        );
    }

    private static void benchPost200NoOp() {
        runBenchmark("post (200 no-op listeners, pure overhead)",
                () -> {
                    EventBus.get().clear();
                    for (int i = 0; i < LISTENERS; i++) {
                        EventBus.get().register(new NoOpListener());
                    }
                },
                () -> EventBus.get().post(new SimpleEvent())
        );
    }

    // ─── Main ────────────────────────────────────────────────────

    public static void main(String[] args) {
        System.out.println();
        System.out.println("  ╔══════════════════════════════════════════════════════════════════════════════════════════════╗");
        System.out.println("  ║                     EventBus Benchmark - Hackware                                          ║");
        System.out.println("  ╠══════════════════════════════════════════════════════════════════════════════════════════════╣");
        System.out.printf( "  ║  Listeners: %d  |  Warmup: %d iters  |  Measure: %d iters%n", LISTENERS, WARMUP_ITERATIONS, MEASURE_ITERATIONS);
        System.out.printf( "  ║  JVM: %s %s%n", System.getProperty("java.vm.name"), System.getProperty("java.version"));
        System.out.printf( "  ║  OS: %s %s%n", System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.println("  ╠══════════════════════════════════════════════════════════════════════════════════════════════╣");
        System.out.println();

        benchPost200Listeners();
        benchPost200HighPriority();
        benchPostCancelled();
        benchPostHierarchy();
        benchPostNoListeners();
        benchPostSingleListener();
        benchPost200NoOp();

        System.out.println();
        System.out.println("  ╚══════════════════════════════════════════════════════════════════════════════════════════════╝");

        EventBus.get().clear();
    }
}
