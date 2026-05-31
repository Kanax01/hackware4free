// ── EventBus Benchmark task ──
// Run with: ./gradlew benchmarkEventBus

val mainSourceSet = the<JavaPluginExtension>().sourceSets["main"]

tasks.register<JavaExec>("benchmarkEventBus") {
    group = "benchmark"
    description = "Runs the custom EventBus micro-benchmark."
    mainClass.set("me.hackware.api.event.EventBusBenchmark")
    classpath = mainSourceSet.runtimeClasspath
    jvmArgs(
        "-server",
        "-Xms512m",
        "-Xmx512m",
        "-XX:MaxMetaspaceSize=512m",
        "-XX:CompressedClassSpaceSize=256m",
        "-XX:+UseG1GC",
        "-XX:-TieredCompilation",       // go straight to C2 for stable timings
        "-XX:CompileThreshold=1"        // compile early
    )
}

// ── AutoCrystal Calculation Benchmark task ──
// Run with: ./gradlew benchmarkAutoCrystal

tasks.register<JavaExec>("benchmarkAutoCrystal") {
    group = "benchmark"
    description = "Runs the AutoCrystal damage calculation benchmark."
    mainClass.set("me.hackware.client.systems.modules.categories.combat.autocrystal.AutoCrystalBenchmark")
    classpath = mainSourceSet.runtimeClasspath
    jvmArgs(
        "-server",
        "-Xms512m",
        "-Xmx512m",
        "-XX:+UseG1GC",
        "-XX:-TieredCompilation",
        "-XX:CompileThreshold=1"
    )
}
